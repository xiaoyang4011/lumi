"""Route to an existing thread by stable ID. No real speech or live turns."""
import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch

from mac import service
from mac.bridge import Dialogue, Link
from mac.codex_link import Problem, Threads

PIN = dict(id='12345678-1234-1234-1234-123456789012',cwd='/test/demo_project')
SESSION = 'c'*32


class DefaultThreadTests(unittest.TestCase):
    def setUp(self):
        self.events=[]
        self.stored = patch('mac.codex_link.saved_thread')
        self.row=self.stored.start()
        self.addCleanup(self.stored.stop)
        self.row.return_value=(PIN['cwd'],'{}','openai')
        self.link=link=Link.__new__(Link)
        link.problem=Problem
        link.emit=lambda data,*args:self.events.append(data)
        link.dialogue=Dialogue(lambda rate,audio:'测试',answer=Mock(return_value='临时回答'))
        self.ts=ts=link.threads=Threads(link.emit,PIN)
        self.addCleanup(ts.close)
        self.info=dict(PIN,name='Demo thread',updatedAt=1)
        ts.catalog.query=Mock(return_value=dict(thread=self.info))
        ts.catalog.last=Mock(return_value=dict(id='prior',status='completed'))
        ts.catalog.summary=Mock(return_value='上次的回答')
        ts.send=Mock()

    def packet(self,op,session=SESSION,**data):
        header=dict(v=1,session=session,target=self.ts.target,id='a'*32,op=op,rate=16000)
        header.update(data)
        self.link.process(header,b'audio' if op=='audio' else b'')

    def test_initial_selection_and_first_voice_use_real_target(self):
        self.packet('idle')
        ts=self.ts
        self.assertEqual(ts.tid,PIN['id'])
        self.assertTrue(ts.target)
        self.assertEqual([e['kind'] for e in self.events],['context'])
        self.assertEqual(self.events[0]['title'],'Demo thread')
        self.assertEqual(self.events[0]['project'],'demo_project')
        self.assertNotIn(PIN['id'],str(self.events))
        self.assertNotIn(PIN['cwd'],str(self.events))
        self.packet('audio')
        self.packet('approve')
        self.assertEqual(ts.send.call_count,1)
        self.assertEqual(ts.send.call_args.args[0]['target'],ts.target)
        self.link.dialogue.answer.assert_not_called()
        self.packet('approve')
        self.assertEqual(ts.send.call_count,1)

    def test_never_redirect_stale_temporary_audio(self):
        self.packet('audio',target='')
        self.packet('approve')
        self.ts.send.assert_not_called()
        self.link.dialogue.answer.assert_not_called()

    def test_corner_receipt_after_validation_once_per_transcript(self):
        self.packet('idle')
        self.packet('audio')
        self.packet('approve',corner=True,id='d'*32)
        self.packet('approve',corner=True)
        self.packet('approve',corner=True)
        self.assertEqual([e['kind'] for e in self.events],
                         ['context','transcript','error','received','error'])
        self.assertEqual(self.events[3],dict(v=1,kind='received',session=SESSION,
                                              id='a'*32,target=self.ts.target))
        self.ts.send.assert_called_once()

    def test_temporary_receipt_precedes_synchronous_answer(self):
        self.packet('idle')
        self.packet('choose',choice='')
        self.packet('audio')
        def answer(text,history):
            self.assertEqual(self.events[-1]['kind'],'received')
            self.assertEqual(self.events[-1]['target'],'')
            return '临时回答'
        self.link.dialogue.answer.side_effect=answer
        self.packet('approve',corner=True)
        self.assertEqual(self.events[-1]['kind'],'answer')
        self.ts.send.assert_not_called()

    def test_manual_choice_survives_reopen_and_reconnect(self):
        self.packet('idle')
        self.ts.catalog.choices={'a'*32:'another'}
        self.ts.catalog.query.return_value=dict(thread=dict(self.info,id='another',name='Demo thread'))
        self.packet('choose',choice='a'*32)
        override=self.ts.target
        self.packet('idle',session='')
        self.packet('idle',session='b'*32)
        self.assertEqual(self.ts.tid,'another')
        self.assertEqual(self.ts.target,override)
        self.assertEqual(self.ts.catalog.query.call_count,2)

    def test_explicit_temporary_mode_also_wins(self):
        self.packet('idle')
        self.packet('choose',choice='')
        self.packet('idle',session='')
        self.packet('audio',session='b'*32)
        self.packet('approve',session='b'*32)
        self.assertFalse(self.ts.target)
        self.link.dialogue.answer.assert_called_once()
        self.ts.send.assert_not_called()

    def test_archived_or_moved_never_uses_a_namesake_or_temp(self):
        self.row.return_value=None
        self.packet('idle')
        self.assertFalse(self.ts.target)
        self.assertEqual(self.events[-1]['kind'],'tip')
        self.ts.catalog.query.assert_not_called()
        self.packet('audio')
        self.packet('approve')
        self.ts.send.assert_not_called()
        self.link.dialogue.answer.assert_not_called()
        self.row.return_value=('/test/other','{}','openai')
        self.packet('idle',session='b'*32)
        self.assertFalse(self.ts.target)
        self.row.return_value=(PIN['cwd'],'{}','openai')
        self.packet('idle',session='d'*32)
        self.assertEqual(self.ts.tid,PIN['id'])
        self.info['cwd']='/test/other'
        with self.assertRaises(Problem):
            self.ts.catalog.read(PIN['id'])

    def test_rename_same_id_and_project_preserves_binding(self):
        self.info['name']='Renamed'
        self.packet('idle')
        self.assertEqual(self.ts.tid,PIN['id'])
        self.assertEqual(self.events[-1]['title'],'Renamed')

    def test_local_setting_is_scoped_to_enrolled_device(self):
        with TemporaryDirectory() as folder, patch.object(service,'BUILD',Path(folder)):
            cfg=dict(uid='livingroom')
            self.assertIsNone(service.default_thread(cfg))
            path=Path(folder)/'default-thread.json'
            path.write_text(json.dumps(dict(PIN,**cfg)))
            self.assertEqual(service.default_thread(cfg),PIN)
            self.assertEqual(service.default_thread({'uid':'elsewhere'}),{})
            path.write_text('{"uid":')
            self.assertEqual(service.default_thread(cfg),{})
            path.write_text(json.dumps(dict(PIN,uid='livingroom',id='Demo thread')))
            self.assertEqual(service.default_thread(cfg),{})
