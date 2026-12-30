import unittest
from unittest.mock import Mock, patch
import threading
from mac.codex_link import Catalog, Task, Threads, Problem, status_of, safe_prompt
from mac.bridge import Dialogue, Link

class TestSessions(unittest.TestCase):
    def setUp(self):
        self.owner=Mock(lock=threading.RLock())
        self.task=Task(self.owner,'target','local-thread','hello',{'session':'abc','id':'nonce'},True)
        self.task.turn='turn'
        self.task.rpc=Mock()
        self.prompt={'id':9,'method':'item/commandExecution/requestApproval',
            'params':dict(threadId='local-thread',turnId='turn',command='ls -la',cwd='/tmp')}

    def test_confirmation_is_explicit_and_one_time(self):
        self.task.event(self.prompt)
        self.task.rpc.send.assert_not_called()
        key=next(iter(self.task.pending))
        body=self.task.pending[key][1]
        self.assertEqual(body['options'][0]['label'],'拒绝')
        with self.assertRaises(Problem): self.task.reply(key,'accept')
        self.task.rpc.send.assert_not_called()
        self.task.reply(key,body['options'][1]['key'])
        self.task.rpc.send.assert_called_once_with({'id':9,'result':{'decision':'accept'}})
        with self.assertRaises(Problem): self.task.reply(key,body['options'][1]['key'])

    def test_wrong_turn_and_resolved_prompts_do_nothing(self):
        self.task.event(dict(self.prompt,params=dict(self.prompt['params'],turnId='other')))
        self.assertFalse(self.task.pending)
        self.task.event(self.prompt)
        self.task.event(dict(method='serverRequest/resolved',params=dict(threadId='local-thread',requestId=9)))
        self.assertFalse(self.task.pending)
        self.task.rpc.send.assert_not_called()

    def test_secrets_and_additional_permissions_never_get_accept(self):
        for kw in (dict(command='token=abc'),dict(command='x'*901),dict(additionalPermissions={'network':True})):
            prompt=dict(self.prompt,params=dict(self.prompt['params'],**kw))
            _,text,choices=safe_prompt(prompt)
            self.assertNotIn('token=abc',text)
            self.assertNotIn('accept',[d.get('decision') for _,d in choices])

    def test_pending_answer_identifies_question(self):
        p={'method':'item/tool/requestUserInput','params':dict(questions=[dict(
          id='x',question='What?',options=[dict(label='A'),dict(label='B')])])}
        self.assertEqual(safe_prompt(p)[2][1][1],dict(answers={'x':dict(answers=['B'])}))

    def test_voice_is_routed_only_to_selected_thread(self):
        submit=Mock()
        d=Dialogue(lambda sr,pcm:'已确认',answer=Mock(side_effect=AssertionError))
        h={'id':'b'*32,'session':'c'*32,'v':1,'op':'audio','rate':16000}
        d.handle(h,b'pcm',submit)
        confirm=dict(h,op='approveVoice')
        self.assertIsNone(d.handle(confirm,submit=submit))
        self.assertEqual(d.handle(confirm,submit=submit)['kind'],'error')
        submit.assert_called_once_with(confirm,'已确认')
        with self.assertRaises(Problem): Threads.require_target(Mock(target='new'),{'target':'previous'})

    def test_incomplete_external_turn_is_not_idle(self):
        self.assertEqual(status_of({},dict(status='interrupted',completedAt=None)),'external')
        self.assertEqual(status_of({},dict(status='completed',completedAt=1234)),'idle')
        self.assertEqual(status_of(dict(status={'type':'active','activeFlags':['waitingOnApproval']}),{}),'confirm')

    def test_intermediate_events_never_generate_cards(self):
        self.task.event(dict(method='turn/plan/updated',params=dict(threadId='local-thread',
            turnId='turn',plan=[dict(status='completed',step='sensitive'),dict(status='pending')])))
        self.task.event(dict(method='item/started',params=dict(threadId='local-thread',
            turnId='turn',item=dict(type='commandExecution'))))
        self.task.event(dict(method='item/completed',params=dict(threadId='local-thread',
            turnId='turn',item=dict(type='agentMessage',phase='commentary',text='中间更新'))))
        self.assertFalse(self.task.answer)
        self.owner.note.assert_not_called()

    def test_changed_project_is_never_sent(self):
        self.owner.catalog.read.return_value={'cwd':'/tmp/original'}
        self.owner.catalog.last.return_value={'status':'completed'}
        with patch('mac.codex_link.Rpc') as rpc:
            rpc.return_value.call.return_value={'thread':{'id':'local-thread','status':{'type':'idle'}},
                                                'cwd':'/tmp/changed'}
            self.task.run()
        self.assertEqual([x.args[0] for x in rpc.return_value.call.call_args_list],['thread/resume'])
        self.assertIn('目录', self.owner.finished.call_args.args[1])

    def test_busy_mac_thread_is_not_opened_for_writing(self):
        self.owner.catalog.read.return_value={'cwd':'/tmp/original'}
        self.owner.catalog.last.return_value={'status':'interrupted','completedAt':None}
        with patch('mac.codex_link.Rpc') as rpc:
            self.task.run()
            rpc.assert_not_called()
        self.assertIn('本次未发送', self.owner.finished.call_args.args[1])

    def test_catalog_keys_expire_on_page_change(self):
        catalog=Catalog()
        row=dict(id='private-id',name='Example',cwd='/sample/example/project',updatedAt=1234)
        catalog.query=Mock(side_effect=[dict(data=[row,dict(row,parentThreadId='sub')],
                                            nextCursor='next'),dict(data=[])])
        page=catalog.page(0)
        self.assertEqual(len(page['rows']),1)
        self.assertNotIn('private-id',str(page))
        self.assertNotIn('/sample',str(page))
        key=page['rows'][0]['key']
        self.assertEqual(catalog.lookup(key),'private-id')
        catalog.page(1)
        with self.assertRaises(Problem): catalog.lookup(key)

    def test_switch_invalidates_transcript_decisions_and_old_notifications(self):
        link=Link.__new__(Link)
        link.threads=ts=Threads(Mock())
        self.addCleanup(ts.close)
        link.emit=Mock()
        link.dialogue=Dialogue(lambda rate,audio:'测试',answer=Mock(side_effect=AssertionError))
        link.problem=Problem
        ts.target='a'*32
        ts.tid='first'
        ts.send=Mock()
        ts.catalog.lookup=Mock(return_value='second')
        ts.catalog.read=Mock(return_value=dict(id='second',updatedAt=1234,cwd='/tmp/project'))
        ts.catalog.last=Mock(return_value={})
        packet=dict(v=1,session='c'*32,id='d'*32,op='audio',rate=16000,target=ts.target)
        link.process(packet,b'pcm')
        link.process(dict(packet,op='choose',id='e'*32,choice='f'*32))
        self.assertEqual(ts.tid,'second')
        self.assertNotEqual(packet['target'],ts.target)
        link.process(dict(packet,op='approveVoice'))
        link.process(dict(packet,op='approveVoice',target=ts.target))
        ts.send.assert_not_called()
        stale_request=dict(packet,op='decision',request='1'*32,choice='2'*32)
        with self.assertRaises(Problem): ts.decide(stale_request)
        ts.emit.reset_mock()
        ts.note(packet['target'],'done','old task')
        ts.emit.assert_not_called()

    def test_pending_prompt_stays_available_after_leaving_app(self):
        ts=Threads(Mock())
        self.addCleanup(ts.close)
        self.task.parent=ts
        ts.tid=self.task.tid
        ts.target=self.task.target
        ts.jobs[ts.tid]=self.task
        ts.session=''
        self.task.event(self.prompt)
        notice=ts.emit.call_args.args[0]
        self.assertEqual(notice['level'],'confirm')
        self.assertNotIn('ls -la',str(notice))
        self.task.rpc.send.assert_not_called()
        ts.session='f'*32
        ts.sync()
        self.assertIn('ls -la',ts.emit.call_args.args[0]['prompt']['question'])
        self.task.rpc.send.assert_not_called()
