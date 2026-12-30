"""Only simulated devices and anonymous pipes. Never read the user's desktop."""
import os
import struct
import unittest
from unittest import mock
from mac import service


class ScreenTests(unittest.TestCase):
    def test_malformed_native_frame_stops_before_transfer(self):
        for size,displays in [(service.MAX_FRAME+1,1),(-6,1),(1,0),(1,65)]:
            with mock.patch.object(service,'tell'), mock.patch.object(service,'io_until',
                    return_value=struct.pack('>ii',size,displays)) as read:
                with self.assertRaises(SystemExit): service.request_image('b'*32,0)
                read.assert_called_once_with(0,8)

    def test_io_timeout_and_early_eof(self):
        read,write=os.pipe()
        try:
            os.write(write,b'abc')
            self.assertEqual(service.io_until(read,3),b'abc')
            with self.assertRaises(TimeoutError): service.io_until(read,1,seconds=.01)
        finally:
            os.close(write)
            try:
                with self.assertRaises(EOFError): service.io_until(read,1)
            finally:
                os.close(read)
