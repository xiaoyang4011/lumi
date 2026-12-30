import unittest
from unittest.mock import Mock

import numpy as np
from mac.bridge import Recognizer, MAX_AUDIO


class TestVoiceKey(unittest.TestCase):
    def test_long_hold_preserves_all_samples_and_text(self):
        rate = 16000
        signal = np.ones(rate * 55, dtype=np.float32)
        signal[18*rate:18*rate+1600] = 0
        parts = list(Recognizer.chunks(signal, rate))
        self.assertEqual(parts[0].size, 18*rate+800)
        self.assertTrue(all(len(p) <= 20*rate for p in parts))
        np.testing.assert_array_equal(np.concatenate(parts), signal)
        recognizer = Recognizer.__new__(Recognizer)
        recognizer.engine = Mock()
        recognizer.engine.create_stream.return_value.result.text = '<|zh|>'+'字'*90
        self.assertEqual(recognizer(rate, (signal*5000).astype('<i2').tobytes()), '字'*(90*len(parts)))
        self.assertEqual(recognizer.engine.decode_stream.call_count, len(parts))
        self.assertEqual(recognizer(rate,b'\x7f'*(MAX_AUDIO+2)), '')
        self.assertEqual(recognizer(rate,bytes(MAX_AUDIO)), '')
        self.assertEqual(recognizer(48000,b'\x7f'*960002),'')
