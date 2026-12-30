import subprocess
import unittest
from unittest.mock import patch
from mac.bridge import Dialogue, ask_codex, CODEX_ARGS
from mac.lan import unpack


def msg(op, code='a', session='1'):
    return dict(v=1, op=op, session=session * 32, id=code * 32, rate=16000)


class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.calls = []
        def answer(text, history):
            self.calls.append((text, history))
            return '已收到。'
        self.dialogue = Dialogue(lambda rate, pcm: '第二次' if pcm == b'2' else '问题', answer)

    def test_preview_only_and_approval_cannot_replace_transcript(self):
        t = self.dialogue.handle(msg('audio'), b'1')
        self.assertEqual(t['kind'], 'transcript')
        self.assertEqual(self.calls, [])
        self.assertEqual(self.dialogue.handle(msg('approve','b'))['kind'], 'error')
        self.assertEqual(self.dialogue.handle(msg('approve'), b'override')['kind'], 'error')
        self.dialogue.handle(dict(msg('approve'), value='another message'))
        self.dialogue.handle(msg('approve'))
        self.assertEqual(self.calls, [('问题', [])])

    def test_cancel_and_expiry(self):
        for stop in ['cancel', 'expired', 'background', 'new_request']:
            self.dialogue.handle(msg('audio'), b'1')
            if stop == 'cancel':
                self.dialogue.handle(msg('cancel'))
            elif stop == 'expired':
                self.dialogue.pending = ('a'*32, 'old', 0)
            elif stop == 'new_request':
                self.dialogue.handle(msg('audio', 'b'), b'2')
            else:
                self.dialogue.handle(dict(v=1, op='idle', session=''))
            self.assertEqual(self.dialogue.handle(msg('approve'))['kind'], 'error')
        self.assertFalse(self.calls)

    def test_recent_context_stays_in_foreground_session(self):
        for n in range(5):
            self.dialogue.handle(msg('audio'), b'1')
            self.dialogue.handle(msg('approve'))
        self.assertEqual(len(self.calls[-1][1]), 3)
        self.dialogue.handle(msg('audio', session='2'), b'2')
        self.dialogue.handle(msg('approve', session='2'))
        self.assertEqual(self.calls[-1], ('第二次', []))

    def test_command_limits(self):
        with patch('mac.bridge.subprocess.run') as run:
            run.return_value = subprocess.CompletedProcess([],0,'正确'.encode())
            self.assertEqual(ask_codex('问题', []), '正确')
            self.assertNotIn('问题', run.call_args.args[0])
            self.assertIn('问题', run.call_args.kwargs['input'].decode())
            self.assertFalse(run.call_args.kwargs.get('shell',False))
            self.assertIn('read-only', CODEX_ARGS)
            self.assertIn('--ephemeral', CODEX_ARGS)

    def test_invalid_frames_not_sent(self):
        with self.assertRaises(ValueError):
            self.dialogue.handle(*unpack(b'not a packet'))
        self.assertFalse(self.calls)


if __name__ == '__main__':
    unittest.main()
