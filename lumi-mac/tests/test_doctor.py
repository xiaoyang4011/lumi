import io
import json
from contextlib import redirect_stdout
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from mac import doctor


class DoctorTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.build = self.home / 'build'
        self.build.mkdir()
        host = self.home / 'Applications/Lumi.app/Contents/MacOS/LumiHost'
        host.parent.mkdir(parents=True)
        host.touch()
        self.apk = self.home / 'example.apk'
        self.apk.write_bytes(b'example')
        (host.parent/'LumiLink').touch()
        bundled = host.parent.parent/'Resources/updates/Lumi-TV.apk'
        bundled.parent.mkdir(parents=True)
        bundled.write_bytes(self.apk.read_bytes())
        self.current = dict(updated=1000, pid=23, connection='wss', connected=True,
                            state='ready', screenAllowed=False)
        (self.build/'lan').mkdir()
        self.write('lan/peer.json', dict(key='do-not-print', uid='2' * 64))
        for ctx in (patch.object(doctor, 'HOME', self.home), patch.object(doctor, 'BUILD', self.build),
                    patch.object(doctor.time, 'time', return_value=1005)):
            ctx.start()
            self.addCleanup(ctx.stop)

    def write(self, name, data):
        (self.build / name).write_text(json.dumps(data))

    def report(self, **fields):
        self.write('status.json', {**self.current, **fields})
        stream = io.StringIO()
        with redirect_stdout(stream):
            checks = dict(doctor.status(self.apk))
        self.assertNotIn('do-not-print', stream.getvalue())
        return checks, stream.getvalue()

    @patch.object(doctor.os, 'kill')
    def test_optional_screen_permission_and_apk_check(self, probe):
        checks, out = self.report()
        probe.assert_called_once_with(23, 0)
        self.assertTrue(all(checks.values()))
        self.assertIn('录屏权限    否', out)
        self.apk.write_bytes(b'changed')
        self.assertFalse(self.report()[0]['指定 APK 与 Mac 内置包一致'])
        self.apk.unlink()
        self.assertFalse(self.report()[0]['指定 APK 与 Mac 内置包一致'])

    @patch.object(doctor.os, 'kill')
    def test_ignore_stale_or_malformed_state(self, probe):
        for stamp in (974, 1006, '1000', None):
            checks, _ = self.report(updated=stamp)
            self.assertNotIn('当前连接', checks)
            self.assertFalse(all(checks.values()))
        probe.assert_not_called()
        (self.build / 'lan/peer.json').write_text('{broken')
        self.assertFalse(self.report()[0]['已登记直连电视'])

    @patch.object(doctor.os, 'kill')
    def test_avoid_claiming_inactive_host_is_connected(self, probe):
        for pid in (-1, None, True, 0):
            self.assertNotIn('当前连接', self.report(pid=pid)[0])
        probe.assert_not_called()
        probe.side_effect = ProcessLookupError
        self.assertNotIn('当前连接', self.report()[0])
        probe.side_effect = PermissionError
        checks, out = self.report()
        self.assertIn('仅报告最近的状态快照', out)
        self.assertNotIn('菜单栏进程仍在运行', checks)

    @patch.object(doctor.os, 'kill')
    def test_nonstandard_states_never_echo_raw_content(self, probe):
        for state in ('wrong', 'waiting', 'do-not-print', ['do-not-print']):
            checks, _ = self.report(state=state)
            self.assertFalse(checks['当前连接'])
        self.assertFalse(self.report(connected='true')[0]['当前连接'])
        self.assertFalse(self.report(connection='')[0]['当前连接'])

    @patch.object(doctor.shutil, 'which', return_value='/mock/codex')
    @patch.object(doctor, 'runs', return_value=True)
    def test_prebuilt_skips_compiler_and_checks_both_entrypoints(self, run, which):
        checks = dict(doctor.preflight(self.apk))
        self.assertTrue(all(checks.values()))
        self.assertNotIn('JDK 17', checks)
        self.assertNotIn('Android Build-Tools', checks)
        which.assert_called_once_with('codex', path=doctor.HOST_PATH)
        run.assert_any_call('/mock/codex', 'login', 'status', host=True)
        self.assertIn(('app-server', '--help'), [c.args[1:] for c in run.call_args_list])
        run.return_value = False
        self.assertFalse(all(dict(doctor.preflight(self.apk)).values()))
