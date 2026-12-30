"""Only local buffers, stubs and public protocol constants. No display or device required."""
import json
import os
import tempfile
from pathlib import Path
import struct
import unittest
from unittest.mock import Mock, patch

from mac import bridge, lan, service


class DeliveryTests(unittest.TestCase):
    def test_bounded_pending_and_recovery(self):
        f=service.DeliveryWindow(True)
        self.assertTrue(f.feedback(8,10))
        for i in range(4):
            f.pending.append(10+i*.033)
        self.assertFalse(f.feedback(8,10.18))
        self.assertLess(f.rate,30)
        self.assertTrue(f.feedback(12,10.2))
        self.assertEqual(f.pending,[])
        prev=f.rate
        f.pending.append(13)
        self.assertTrue(f.feedback(13,13.04))
        self.assertGreater(f.rate,prev)
        self.assertLessEqual(f.rate,30)

    def test_unacknowledged_still_frame_expires(self):
        f=service.DeliveryWindow(True)
        self.assertTrue(f.feedback(0,0))
        f.pending.append(1)
        with self.assertRaises(TimeoutError): f.feedback(0,3.01)

    def test_buffer_cannot_be_opened_by_invalid_counters(self):
        for n in [4,7,90000]:
            f=service.DeliveryWindow(False)
            f.feedback(5,1)
            f.pending.append(1)
            with self.assertRaises(ValueError): f.feedback(n,1.25)
            self.assertEqual(f.rate,0)
        self.assertEqual(f.limit,2)

    def test_exact_private_packet_and_control_words(self):
        frame=b'L264'+b'\x00'*200
        for rate in [0,24]:
            for payload in (frame,b''):
                packet=struct.pack('>ii',len(payload),1)+payload
                reader,writer=os.pipe()
                os.write(writer,packet)
                try:
                    read=service.io_until
                    with patch.object(service,'tell') as tell, patch.object(service,'io_until',
                            side_effect=lambda _,*a,**kw: read(reader,*a,**kw)):
                        got=service.request_image('a'*32,2,rate)
                        self.assertEqual(got,packet)
                        self.assertEqual(len(tell.call_args.args),4 if rate else 3)
                finally: os.close(reader);os.close(writer)


class DesktopVisitTests(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.image = Mock()
        self.host = lan.Host(Path(root.name), Mock(), Mock(), self.image, service.DeliveryWindow)
        self.host.control = object()
        self.host.peer = object()
        self.key = 'a' * 32
        self.host.current = dict(desktop=self.key, display=0, avc=True)

    def visit(self, *counters):
        ws = Mock()
        ws.recv.side_effect = [json.dumps(dict(desktop=self.key)),
                               *(struct.pack('>II', 0x4c554d49, n) for n in counters), b'']
        self.host.serve_view(ws, self.host.peer)
        return [call.args[0] for call in ws.send.call_args_list if not isinstance(call.args[0], str)]

    def test_invalid_visit_never_requests_a_frame(self):
        for change in [dict(desktop='b'*32), dict(session='c'*32), dict(display=-1),
                       dict(display=64), dict(display=True), dict(display='0')]:
            with self.subTest(change=change):
                self.host.current = {'desktop': self.key, **change}
                self.visit(0)
                self.image.assert_not_called()

    @patch.dict(os.environ, LUMI_VIDEO='1')
    def test_encoder_failure_limits_fallback_to_this_visit(self):
        self.image.return_value = struct.pack('>ii', -5, 1)
        self.assertEqual(self.visit(0), [])
        self.image.assert_called_once_with(self.key, 0, 30)
        self.image.return_value = struct.pack('>ii', 0, 1)
        self.visit(0)
        self.image.assert_called_with(self.key, 0, 0)
        self.key = self.host.current['desktop'] = 'b' * 32
        self.visit(0)
        self.image.assert_called_with(self.key, 0, 30)

    @patch.dict(os.environ, LUMI_VIDEO='1')
    def test_stopping_sharing_is_not_throttled_with_idle_frames(self):
        idle, stopped = (struct.pack('>ii', code, 1) for code in (0, -4))
        self.image.side_effect = [idle, idle, stopped]
        self.assertEqual(self.visit(0, 0, 0), [idle, stopped])
        self.assertIsNone(self.host.view)


class VoiceModelTests(unittest.TestCase):
    @patch('mac.bridge.Recognizer')
    @patch('mac.bridge.threading.Timer')
    def test_lazy_reuse_and_old_timer_cannot_drop_new_session(self,timer,create):
        v=bridge.VoiceModel()
        v.foreground(False)
        create.assert_not_called()
        v.foreground(True)
        v(16000,b'first')
        v.foreground(False)
        seen=v.generation
        v.foreground(True)
        v._release(seen)
        v(16000,b'second')
        create.assert_called_once()
        self.assertEqual(create.return_value.call_count,2)
        v.foreground(False)
        v._release(v.generation)
        self.assertIsNone(v.engine)
        timer.return_value.start.assert_called()
