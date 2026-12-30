"""Check the handoff artifact without a TV, browser, account, or network."""
import re
import subprocess
import unittest

from docs import export


class GuideTest(unittest.TestCase):
    def test_internal_destinations_and_offline_assets(self):
        guide = export.render()
        ids = re.findall(r'\bid="([^"]+)"', guide)
        self.assertEqual(len(set(ids)), len(ids))
        for link in re.findall(r'href="([^"]+)"', guide):
            if not link.startswith('https://'):
                self.assertTrue(link.startswith('#'))
                self.assertIn(link[1:], ids)
        self.assertIn('architecture-default', ids)
        self.assertIn('agent-pair', ids)
        self.assertIn('setup-check', ids)
        self.assertNotIn('@@', guide)
        self.assertNotIn('language-mermaid', guide)
        assets = re.findall(r'\bsrc="([^"]+)"', guide)
        self.assertTrue(assets)
        self.assertTrue(all(a.startswith('data:') for a in assets))

    def test_examples_parse_without_execution(self):
        examples = 0
        for page in export.PAGES:
            text = (export.HERE / (page.upper() + '.md')).read_text()
            for code in re.findall(r'^[~`]{3}sh\n(.*?)^[~`]{3}', text, re.M | re.S):
                examples += 1
                subprocess.run(['/bin/bash', '-n'], input=code, text=True, check=True)
                for python in re.findall(r"<<'PY'\n(.*?)\nPY$", code, re.M | re.S):
                    compile(python, '<installation example>', 'exec')
        self.assertGreater(examples, 0)
