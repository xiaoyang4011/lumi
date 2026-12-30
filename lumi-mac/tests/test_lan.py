"""Real loopback TLS, isolated test identities, mock audio and synthetic frame only."""
import asyncio
import base64
import hashlib
import json
import secrets
import ssl
import struct
from pathlib import Path
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import ec
from websockets.asyncio.client import connect
from websockets.sync.server import serve
from websockets.exceptions import ConnectionClosed
from mac import lan, service, bridge


class Client:
    # Drive client TLS on one event loop, like Android. In particular do not start a
    # concurrent SSL_read on the socket before writing the HTTP upgrade request.
    def __init__(self, loop, url, context):
        self.loop = loop
        async def open_link():
            return await connect(url, ssl=context,server_hostname='lumi.local',
                                 proxy=None,compression=None,close_timeout=.5,open_timeout=5)
        self.socket = self.run(open_link())

    def run(self, action, timeout=6):
        return asyncio.run_coroutine_threadsafe(action, self.loop).result(timeout)

    def send(self, message):
        self.run(self.socket.send(message))

    def recv(self, timeout=5):
        return self.run(self.socket.recv(), timeout)

    def close(self):
        self.run(self.socket.close())


class LAN(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        self.events=[]
        self.key=ec.generate_private_key(ec.SECP256R1())
        self.frame=struct.pack('>ii',4,1)+b'test'
        self.host=lan.Host(self.root,lambda *event:self.events.append(event),
                           lambda _:None,lambda *args:self.frame,service.DeliveryWindow)
        self.server=serve(self.host.handle,'127.0.0.1',0,ssl=self.host.ssl,compression=None,close_timeout=.1)
        self.port=self.server.socket.getsockname()[1]
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True)
        self.thread.start()
        self.loop = asyncio.new_event_loop()
        self.client_thread = threading.Thread(target=self.loop.run_forever,daemon=True)
        self.client_thread.start()
        self.addCleanup(self.stop)
        self.ctx=ssl.create_default_context(cafile=str(self.root/'lan/identity.pem'))

    def stop(self):
        self.loop.call_soon_threadsafe(self.loop.stop)
        self.client_thread.join(2)
        self.loop.close()
        self.server.shutdown()
        self.thread.join(2)
        if self.host.link:
            self.host.link.close()

    def command(self,value):
        lan.atomic(self.root/'lan/command',value.encode())
        self.host.tick()

    def socket(self,op):
        ws=Client(self.loop,f'wss://127.0.0.1:{self.port}/v1/{op}',self.ctx)
        self.addCleanup(ws.close)
        return ws

    def handshake(self, op, *, wrong_path=False):
        ws=self.socket(op)
        key=base64.b64encode(self.key.public_key().public_bytes(
            ser.Encoding.DER,ser.PublicFormat.SubjectPublicKeyInfo)).decode()
        n=secrets.token_hex(32)
        lan.send(ws,key=key,commit=hashlib.sha256(n.encode()).hexdigest())
        answer=lan.get_json(ws)
        if answer.get('state')!='challenge':
            return ws,answer['state'],''
        transcript='\n'.join(('lumi-v1','/v1/'+('other' if wrong_path else op), self.host.pin,
                              key,answer['nonce'],n)).encode()
        sig=self.key.sign(transcript,ec.ECDSA(hashes.SHA256()))
        lan.send(ws,nonce=n,sig=base64.b64encode(sig).decode())
        code='%06d'%(int.from_bytes(hashlib.sha256(transcript).digest()[:4],'big')%1000000)
        return ws,lan.get_json(ws)['state'],code

    def pair(self):
        self.command('open')
        ws,state,code=self.handshake('pair')
        self.assertEqual(state,'compare')
        self.assertIn(('pair',code),self.events)
        self.command('accept '+code)
        self.assertFalse(self.host.peer)
        lan.send(ws, allow=True)
        self.assertEqual(lan.get_json(ws)['state'],'paired')
        ws.close()

    def test_mutual_approval_denied_then_revoke(self):
        self.assertEqual(lan.get_json(self.socket('pair'))['state'],'closed')
        self.command('open')
        ws,state,code=self.handshake('pair')
        lan.send(ws,allow=True)
        self.command('cancel')
        with self.assertRaises(ConnectionClosed):
            ws.recv(timeout=2)
        self.assertIsNone(self.host.peer)
        self.pair()
        self.assertEqual(lan.get_json(self.socket('pair'))['state'],'closed')
        control,state,_=self.handshake('link')
        self.assertEqual(state,'ready')
        self.command('forget')
        with self.assertRaises(ConnectionClosed):
            control.recv(timeout=2)
        self.assertEqual(lan.get_json(self.socket('link'))['state'],'revoked')
        self.assertIsNone(self.host.load())

    def test_key_identity_and_channel_isolation(self):
        self.pair()
        self.assertEqual(self.host.pin,lan.identity(self.root/'lan')[1])
        for file in ('identity.pem','peer.json'):
            self.assertEqual((self.root/'lan'/file).stat().st_mode&0o077,0)
        with self.assertRaises(ConnectionClosed):
            self.handshake('link',wrong_path=True)
        self.key=ec.generate_private_key(ec.SECP256R1())
        self.assertEqual(self.handshake('link')[1],'revoked')

    def test_control_and_desktop_require_live_visit(self):
        with patch.object(bridge.VoiceModel,'foreground'), \
             patch.object(bridge.VoiceModel,'__call__',return_value='测试语音'):
            self.pair()
            ws,state,_=self.handshake('link')
            self.assertEqual(state,'ready')
            view,state,_=self.handshake('view')
            lan.send(view,desktop='a'*32)
            with self.assertRaises(ConnectionClosed):
                view.recv(timeout=2)
            def send(op,session='b'*32,pcm=b'',**kwargs):
                ws.send(json.dumps(dict(v=1,id='d'*32,op=op,session=session,rate=16000,
                                        target='',**kwargs)).encode()+b'\n'+pcm)
            send('idle')
            self.assertEqual(json.loads(ws.recv(timeout=3))['kind'],'context')
            send('micTest',pcm=b'\x11\x00'*16000)
            self.assertEqual(json.loads(ws.recv(timeout=3))['kind'],'micCheck')
            self.assertIsNone(self.host.link.dialogue.pending)
            self.assertIsNone(self.host.link.audio_target)
            send('audio',pcm=b'\x11\x00'*16000)
            self.assertEqual(json.loads(ws.recv(timeout=3))['kind'],'transcript')
            send('idle',session='',desktop='a'*32)
            view,state,_=self.handshake('view')
            self.assertEqual(state,'visit')
            lan.send(view,desktop='a'*32)
            self.assertEqual(lan.get_json(view)['state'],'stream')
            view.send(struct.pack('>II',0x4c554d49,0))
            self.assertEqual(view.recv(timeout=3),self.frame)
            send('idle',session='')
            with self.assertRaises(ConnectionClosed):
                view.recv(timeout=2)
            ws.close()
            for _ in range(100):
                if not self.host.control: break
                time.sleep(.01)
            self.assertFalse(self.host.control)
            self.assertIsNone(self.host.link.audio_target)
            self.assertEqual(self.handshake('link')[1],'ready')

    def test_update_only_with_active_control_and_correct_artifact(self):
        self.host.package=self.root/'Lumi-TV.apk'
        sample=b'demo payload'*8000
        self.host.package.write_bytes(sample)
        self.host.package.with_suffix('.code').write_text('101')
        self.host.update=self.host.load_update()
        self.assertEqual(self.host.update['code'],101)
        self.pair()
        with self.assertRaises(ConnectionClosed):
            self.handshake('update')
        control,state,_=self.handshake('link')
        self.assertEqual(state,'ready')
        download,state,_=self.handshake('update')
        self.assertEqual(state,'update')
        self.assertEqual(download.recv(timeout=3)+download.recv(timeout=3),sample)
        self.assertEqual(lan.get_json(download)['state'],'end')
        control.close()

    def test_stale_command_never_reopens_window(self):
        import os
        path=self.root/'lan/command'
        path.write_text('open')
        os.utime(path,(1,1))
        self.host.tick()
        self.assertEqual(lan.get_json(self.socket('pair'))['state'],'closed')

    def test_malformed_messages(self):
        for raw in (b'no newline',b'{}\n',b'{"v":1,"op":"route"}\n', b'{"v":1,"op":"idle"}\nAA',
                    b'{"v":1,"op":"audio"}\nZ',b'{"v":1,"op":"audio"}\n'+bytes(bridge.MAX_AUDIO+2)):
            with self.assertRaises(ValueError):
                lan.unpack(raw)
