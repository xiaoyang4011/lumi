import json
import unittest
from unittest.mock import Mock

from mac import tv_text
from mac.codex_link import Catalog, Task, preview


class TvFormattingTests(unittest.TestCase):
    def test_chinese_emphasis_and_utf16_offsets(self):
        value, ranges=tv_text.render('## 🍿 周末\n\n打开**「放映室」**查看 [介绍](https://example.org/a(b))')
        self.assertEqual(value, '🍿 周末\n打开「放映室」查看 介绍')
        encoded=value.encode('utf-16-le')
        runs={kind:encoded[2*a:2*b].decode('utf-16-le') for a,b,kind in ranges}
        self.assertEqual(runs,{'heading':'🍿 周末','strong':'「放映室」','link':'介绍'})

    def test_lists_nested_quotes_code_and_escaped_text(self):
        ticks=chr(96)*3
        md='- [x] **已完成**\n  - _可选_\n- [ ] 待办\n\n> 说明\n\n'+ticks+'py\n  a_b = 2 ** 3\n'+ticks
        text,ranges=tv_text.render(md)
        self.assertEqual(text,'☑  已完成\n　•  可选\n☐  待办\n说明\n  a_b = 2 ** 3')
        self.assertEqual({k for a,b,k in ranges},{'marker','strong','em','quote','pre'})
        self.assertEqual(tv_text.render(r'\*\*保留\*\*')[0],'**保留**')
        self.assertEqual(tv_text.render('3. 第三\n4. 第四')[0],'3.  第三\n4.  第四')
        self.assertEqual(tv_text.render(chr(96)+'foo_bar **x**'+chr(96))[0],'foo_bar **x**')

    def test_table_preserves_columns_and_no_delimiter_row(self):
        raw='|型号|状态|片长|\n|:--|--:|--|\n|A|**就绪**|60 分钟|\n|B|等待||'
        text,ranges=tv_text.render(raw)
        self.assertEqual(text,'型号\t状态\t片长\nA\t就绪\t60 分钟\nB\t等待\t—')
        self.assertIn([0,len(text),'table'],ranges)

    def test_only_assistant_body_is_formatted(self):
        command='echo **/*.py && echo _literal_'
        prompt={'question':command,'options':[{'label':'**不改**'}]}
        for kind in ('transcript','error','notice','tip','catalog','accepted'):
            obj=dict(kind=kind,value=command,prompt=prompt)
            self.assertIs(tv_text.for_tv(obj),obj)
        for kind in ('answer','selected','context'):
            obj=dict(kind=kind,value='**成功**',prompt=prompt)
            wire=tv_text.for_tv(obj)
            self.assertEqual(wire['value'],'成功')
            self.assertEqual(wire['styles'],[[0,2,'strong']])
            self.assertIs(wire['prompt'],prompt)
            self.assertEqual(obj['value'],'**成功**')

    def test_live_and_saved_answers_keep_line_boundaries(self):
        raw='## 结果\n\n1. **甲**\n2. 乙'
        item=dict(type='agentMessage',phase='final_answer',text=raw)
        cat=Catalog()
        cat.query=Mock(return_value=dict(data=[item]))
        saved=cat.summary('thread',dict(id='turn'))
        task=Task(Mock(),'target','thread','question',{},False)
        task.turn='turn'
        task.event(dict(method='item/completed',params=dict(threadId='thread',turnId='turn',item=item)))
        self.assertEqual(saved,raw)
        self.assertEqual(task.answer,raw)
        self.assertEqual(tv_text.render(saved)[0], '结果\n1.  甲\n2.  乙')

    def test_card_is_plain_short_and_has_no_link_target(self):
        answer='## **已完成**\n- [介绍](https://example.org/private)\n- ![图](file:///private/example.png)'
        self.assertEqual(preview(answer),'已完成 介绍 图')
        self.assertEqual(preview('[文件](/demo/A B/Docs/report(1).pdf)'), '文件')
        self.assertEqual(preview('**验证码** 123456'),'任务已完成，打开会话查看')
        self.assertEqual(preview('[查看](https://example.org)\n'+'字'*50),'查看 '+'字'*45+'…')

    def test_bounded_frame_and_styles_when_clipped(self):
        wire=tv_text.for_tv(dict(kind='answer',value='**🍿** '*2500,target='1'*32,id='2'*32,session='3'*32))
        self.assertTrue(wire['value'].endswith('…'))
        self.assertLessEqual(len(wire['styles']),tv_text.MAX_STYLES)
        self.assertLess(len(json.dumps(wire,ensure_ascii=False).encode()),32768)
        self.assertLessEqual(max(span[1] for span in wire['styles']),len(wire['value'].encode('utf-16-le'))//2)
