import json
import queue
import unittest
from unittest.mock import Mock, patch

from mac.bridge import Dialogue, Link
from mac.lan import unpack


class VoiceTests(unittest.TestCase):
    def setUp(self):
        self.sent = queue.Queue()
        self.answer = Mock(return_value='回答')
        self.link = Link(Dialogue(lambda rate, raw: '问题', self.answer))
        self.addCleanup(self.link.close)
        self.link.delivery = self.sent.put
        self.assertEqual(json.loads(self.exchange('idle'))['kind'], 'context')

    def exchange(self, op, audio=b''):
        header = dict(v=1, session='a'*32, id='b'*32, op=op, rate=16000, target='')
        frame = json.dumps(header).encode() + b'\n' + audio
        self.link.process(*unpack(frame))
        return self.sent.get(timeout=2)

    def test_confirm_once_and_attach_speech_only_to_final_reply(self):
        with patch('mac.bridge.synthesize', return_value=b'\x00\xff\n\x10') as speak:
            self.assertEqual(json.loads(self.exchange('audio', b'1234'))['kind'], 'transcript')
            envelope, pcm = self.exchange('approveVoice').split(b'\n', 1)
            self.assertEqual(json.loads(envelope)['kind'], 'answer')
            self.assertEqual(pcm, b'\x00\xff\n\x10')
            self.assertEqual(json.loads(self.exchange('approveVoice'))['kind'], 'error')
            speak.assert_called_once_with('回答')
        self.answer.assert_called_once()

    def test_text_only_submission_never_invokes_tts(self):
        with patch('mac.bridge.synthesize') as speak:
            self.exchange('audio', b'1234')
            self.assertEqual(json.loads(self.exchange('approve'))['value'], '回答')
            speak.assert_not_called()

    def test_optional_readout_uses_visible_text(self):
        self.answer.return_value = '**你好**，[朋友](https://example.org)'
        with patch('mac.bridge.synthesize', return_value=b'') as speak:
            self.exchange('audio', b'1234')
            result = json.loads(self.exchange('approveVoice'))
            speak.assert_called_once_with('你好，朋友')
            self.assertEqual(result['value'], '你好，朋友')
            self.assertIn('styles', result)

    def test_voice_check_cannot_authorize_even_a_pending_transcript(self):
        self.exchange('audio', b'1234')
        self.assertEqual(json.loads(self.exchange('micTest', b'1234'))['kind'], 'micCheck')
        self.assertEqual(json.loads(self.exchange('approve'))['kind'], 'error')
        self.answer.assert_not_called()
