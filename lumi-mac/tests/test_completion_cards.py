import unittest
from unittest.mock import Mock
from mac.codex_link import Catalog,Task,Threads,preview


class CompletionCards(unittest.TestCase):
    def setUp(self):
        self.events=[]
        self.ts=ts=Threads(lambda data,*extra:self.events.append(data))
        self.addCleanup(ts.close)
        ts.target='a'*32
        ts.tid='test-thread'
        ts.session='b'*32
        ts.catalog.read=Mock(return_value=dict(status={'type':'notLoaded'}))
        ts.catalog.last=Mock()
        ts.catalog.summary=Mock(return_value='这是测试回复，用来确认电视小窗只显示最终回复的开头。'*3)
        ts.signature=Mock(return_value=None)

    def cards(self):
        return [m for m in self.events if m['kind']=='notice']

    def test_short_complete_long_adds_one_ellipsis(self):
        self.assertEqual(preview('**成功**\n[查看](https://example.org)'), '成功 查看')
        self.assertEqual(preview('文'*48),'文'*48)
        self.assertEqual(preview('文'*47+'🌟文'),'文'*47+'🌟…')
        self.assertEqual(preview('文'*35+'API key 测试'),'任务已完成，打开会话查看')
        self.assertNotIn('123456',preview('验证码是 123456'))
        self.assertEqual(preview(''),'任务已完成，打开会话查看')

    def test_skip_commentary_items_in_saved_history(self):
        c=Catalog()
        c.query=Mock(return_value=dict(data=[
            dict(type='agentMessage',phase='commentary',text='中间进展'),
            dict(type='agentMessage',phase='final_answer',text='最终结果')]))
        self.assertEqual(c.summary('test-thread',dict(id='turn')),'最终结果')

    def test_external_completion_only_once_and_same_text_next_task(self):
        ts=self.ts
        last=ts.catalog.last
        for status in ('inProgress','interrupted','inProgress'):
            last.return_value=dict(id='one',status=status,completedAt=None)
            ts.observe()
        self.assertFalse(self.cards())
        ts.catalog.summary.assert_not_called()
        for tid in ('one','one','one','two','two'):
            last.return_value=dict(id=tid,status='completed',completedAt=200)
            ts.observe()
        self.assertEqual([m['level'] for m in self.cards()],['done','done'])
        self.assertEqual(self.cards()[0]['value'],ts.result[:48]+'…')
        self.assertGreater(len(ts.result),48)

    def test_no_duplicate_after_tv_task_and_external_refresh(self):
        ts=self.ts
        job=Task(ts,ts.target,ts.tid,'提问',dict(v=1,session=ts.session,id='c'*32,target=ts.target),False)
        ts.jobs[ts.tid]=job
        job.acknowledge('one')
        ts.note(ts.target,'progress','工具调用')
        ts.note(ts.target,'plan','任务计划')
        self.assertFalse(self.cards())
        job.ended=True
        job.answer='项目已更新。'
        ts.finished(job,'')
        ts.catalog.last.return_value=dict(id='one',status='completed',completedAt=20)
        ts.observe()
        self.assertEqual([(c['level'],c['value']) for c in self.cards()],[('done','项目已更新。')])

    def test_baseline_not_repeated_and_confirm_remains_actionable(self):
        ts=self.ts
        ts.catalog.lookup=Mock(return_value=ts.tid)
        ts.catalog.read.return_value=dict(id=ts.tid,cwd='/tmp',updatedAt=1,status={'type':'notLoaded'})
        ts.catalog.last.return_value=dict(id='old',status='completed',completedAt=100)
        ts.choose('choice')
        ts.observe()
        self.assertFalse(self.cards())
        ts.catalog.read.return_value['status']=dict(type='active',activeFlags=['waitingOnApproval'])
        ts.observe()
        ts.observe()
        self.assertEqual([m['level'] for m in self.cards()],['confirm'])
        self.assertNotIn('项目',self.cards()[0]['value'])
