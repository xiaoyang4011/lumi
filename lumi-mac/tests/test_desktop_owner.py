"""The desktop app holds the writer while idle. Only a verified conflict permits queueing."""
import json
import os
from pathlib import Path
import sqlite3
from tempfile import TemporaryDirectory
import threading
import unittest
from unittest.mock import Mock, patch

from mac.codex_link import ActiveWriter, Problem, Task, Threads, check_owner_policy, rpc_problem


class OwnerTests(unittest.TestCase):
    def setUp(self):
        self.owner=Mock(lock=threading.RLock(),target='chosen')
        self.owner.closed.wait.return_value=False
        self.info=dict(id='threadA',cwd='/example',modelProvider='openai')
        self.owner.catalog.read.return_value=self.info
        self.previous=dict(id='before',status='completed')
        self.owner.catalog.last.return_value=self.previous
        self.owner.catalog.summary.return_value='已完成'
        self.req='e'*32
        self.task=Task(self.owner,'chosen','threadA','test',dict(session='s',id=self.req,target='chosen',v=1),True)
        self.conflict=rpc_problem('thread/resume',dict(threadId='threadA'),
                    dict(code=-32600,message='thread threadA already has an active writer'))
        auth=patch('mac.codex_link.check_owner_policy')
        self.policy=auth.start()
        self.addCleanup(auth.stop)
        rpc=patch('mac.codex_link.Rpc')
        self.server=rpc.start().return_value
        self.addCleanup(rpc.stop)

    def methods(self):
        return [call.args[0] for call in self.server.call.call_args_list]

    def test_same_id_only_no_fallback_on_turn_start_or_other_resume_errors(self):
        self.assertIsInstance(self.conflict,ActiveWriter)
        for method,tid,code in [('turn/start','threadA',-32600),('thread/resume','threadB',-32600),
                                ('thread/resume','threadA',-32601)]:
            err=rpc_problem(method,dict(threadId=tid),dict(code=code,
                            message='thread threadA already has an active writer'))
            self.assertNotIsInstance(err,ActiveWriter)
            self.assertNotIn('threadA',str(err))

    def test_queue_waits_for_client_id_and_ignores_concurrent_replies(self):
        mine=dict(id='mine',status='interrupted',completedAt=None)
        done=dict(mine,status='completed',completedAt=543)
        another=dict(id='other',status='completed')
        self.server.call.side_effect=[self.conflict,dict(data=[]),
            dict(queuedSubmission=dict(id='entry',clientUserMessageId=self.req)),
            dict(data=[self.previous]),dict(data=[another,mine,self.previous]),
            dict(data=[dict(type='userMessage',clientId='another')]),
            dict(data=[dict(item=dict(type='userMessage',clientId=self.req))]),
            dict(data=[another,done])]
        self.task.run()
        self.assertEqual(self.methods().count('thread/queue/add'),1)
        self.assertNotIn('turn/start',self.methods())
        self.assertEqual(self.server.call.call_args_list[2].args[1],dict(threadId='threadA',
                      clientUserMessageId=self.req,input=[dict(type='text',text='test')]))
        self.owner.emit.assert_called_once()
        self.assertEqual(self.owner.emit.call_args.args[0]['kind'],'accepted')
        self.owner.catalog.summary.assert_called_once_with('threadA',done)
        self.assertEqual(self.task.turn,'mine')
        self.assertEqual(self.task.answer,'已完成')
        self.owner.finished.assert_called_once_with(self.task,'')

    def test_no_retry_on_ambiguous_delivery(self):
        self.server.call.side_effect=[self.conflict,dict(data=[]),Problem('timeout')]
        self.task.run()
        self.assertEqual(self.methods(),['thread/resume','thread/queue/list','thread/queue/add'])
        self.owner.emit.assert_not_called()
        self.assertFalse(self.task.started)

    def test_unrelated_receipt_is_not_accepted(self):
        self.server.call.side_effect=[self.conflict,dict(data=[]),
                        dict(queuedSubmission=dict(id='entry',clientUserMessageId='not-this'))]
        self.task.run()
        self.assertEqual(self.methods().count('thread/queue/add'),1)
        self.owner.emit.assert_not_called()
        self.assertIn('未确认',self.owner.finished.call_args.args[1])

    def test_queue_timeout_does_not_claim_success_or_resend(self):
        self.server.call.side_effect=[self.conflict,dict(data=[]),
                   dict(queuedSubmission=dict(id='entry',clientUserMessageId=self.req)),
                   dict(data=[self.previous])]
        with patch('mac.codex_link.time.monotonic',side_effect=[0,0,37]):
            self.task.run()
        self.owner.emit.assert_not_called()
        self.assertEqual(self.methods().count('thread/queue/add'),1)
        self.assertIn('已进入 Mac 队列',self.owner.finished.call_args.args[1])

    def test_respect_existing_queue(self):
        self.server.call.side_effect=[self.conflict,dict(data=[dict(id='unrelated')])]
        self.task.run()
        self.assertEqual(self.methods(),['thread/resume','thread/queue/list'])
        self.owner.emit.assert_not_called()

    def test_changed_target_or_newer_turn_refuses_queue(self):
        self.owner.catalog.last.side_effect=[self.previous,dict(id='new',status='completed')]
        self.server.call.side_effect=[self.conflict,dict(data=[])]
        self.task.run()
        self.assertNotIn('thread/queue/add',self.methods())
        self.owner.emit.assert_not_called()

    def test_no_queue_on_unsupported_permission(self):
        self.server.call.side_effect=[self.conflict]
        self.policy.side_effect=Problem('权限未核对')
        self.task.run()
        self.assertEqual(self.methods(),['thread/resume'])
        self.owner.emit.assert_not_called()

    def test_error_ends_spinner_before_overlay_and_never_exposes_text_on_card(self):
        emit=Mock()
        ts=Threads(emit)
        self.addCleanup(ts.close)
        ts.session='s'
        ts.target='chosen'
        ts.tid='threadA'
        ts.jobs[ts.tid]=self.task
        self.task.failure_notice='原会话忙'
        ts.finished(self.task,'仅可显示在前台的详细原因')
        frames=[c.args[0] for c in emit.call_args_list]
        self.assertEqual([f['kind'] for f in frames],['error','notice','context'])
        self.assertEqual(frames[1]['value'],'原会话忙')
        self.assertEqual(frames[0]['id'],self.req)
        self.assertEqual(frames[-1]['state'],'idle')


class OwnerPolicyTests(unittest.TestCase):
    def test_fail_closed_on_missing_archived_mismatched_or_unrestricted_policy(self):
        with TemporaryDirectory() as directory, patch.dict(os.environ,CODEX_HOME=directory):
            info=dict(id='ours',cwd='/example',modelProvider='openai')
            dbfile=Path(directory)/'state_5.sqlite'
            with self.assertRaises(Problem):check_owner_policy(info)
            self.assertFalse(dbfile.exists())
            db=sqlite3.connect(dbfile)
            try:
                db.execute('create table threads(id,cwd,model_provider,sandbox_policy,archived)')
                policy=dict(type='managed',file_system=dict(type='restricted',entries=[]))
                db.execute("insert into threads values ('ours','/example','openai',?,0)",(json.dumps(policy),))
                db.commit()
                check_owner_policy(info)
                for wrong in (dict(id='other'),dict(cwd='/changed'),dict(modelProvider='other')):
                    with self.assertRaises(Problem): check_owner_policy(dict(info,**wrong))
                for other in [dict(type='danger-full-access'),dict(type='externalSandbox'),
                        dict(type='managed',file_system=dict(type='unrestricted')),
                        dict(type='managed',file_system=dict(type='restricted',entries=[
                            dict(access='write',path=dict(type='special',value=dict(kind='root')))]))]:
                    db.execute('update threads set sandbox_policy=?',(json.dumps(other),))
                    db.commit()
                    with self.assertRaises(Problem): check_owner_policy(info)
                db.execute("update threads set archived=1,sandbox_policy=?",(json.dumps(policy),))
                db.commit()
                with self.assertRaises(Problem):check_owner_policy(info)
            finally:db.close()
