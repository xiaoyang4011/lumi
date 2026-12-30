"""Lumi LAN v1. Discovery is a hint. Trust is local, per installation, and revocable."""
import base64
import datetime as dt
import hashlib
import ipaddress
import json
import logging
import os
import re
import secrets
import signal
import ssl
import struct
import subprocess
import tempfile
import threading
import time

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.exceptions import InvalidSignature
from websockets.exceptions import ConnectionClosed
from websockets.sync.server import serve

if __package__:
    from . import bridge
else:
    import bridge

PORT = 48176
LOCAL = tuple(map(ipaddress.ip_network, ('10.0.0.0/8','172.16.0.0/12','192.168.0.0/16','127.0.0.0/8')))
MAX_UPDATE = 24 << 20


def atomic(path, data):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    os.replace(f.name, path)


def identity(root):
    root.mkdir(mode=0o700, exist_ok=True)
    path = root/'identity.pem'
    if not path.exists():
        private = ec.generate_private_key(ec.SECP256R1())
        subject = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, 'lumi.local')])
        now = dt.datetime.now(dt.timezone.utc)
        cert = (x509.CertificateBuilder().subject_name(subject).issuer_name(subject)
                .serial_number(x509.random_serial_number()).public_key(private.public_key())
                .not_valid_before(now-dt.timedelta(days=1)).not_valid_after(now+dt.timedelta(days=3650))
                .add_extension(x509.SubjectAlternativeName([x509.DNSName('lumi.local')]), False)
                .sign(private, hashes.SHA256()))
        atomic(path, cert.public_bytes(ser.Encoding.PEM) +
               private.private_bytes(ser.Encoding.PEM, ser.PrivateFormat.PKCS8, ser.NoEncryption()))
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(path)
    return ctx, x509.load_pem_x509_certificate(path.read_bytes()).fingerprint(hashes.SHA256()).hex()


def public(raw):
    if not isinstance(raw, str) or len(raw) > 160:
        raise ValueError('invalid key')
    key = ser.load_der_public_key(base64.b64decode(raw, validate=True))
    if not isinstance(key, ec.EllipticCurvePublicKey) or not isinstance(key.curve, ec.SECP256R1):
        raise ValueError('wrong key type')
    return key


def save_peer(root, key):
    public(key)
    atomic(root/'peer.json', json.dumps(dict(key=key,uid=hashlib.sha256(key.encode()).hexdigest())).encode())


def get_json(ws, seconds=5):
    msg = ws.recv(timeout=seconds)
    if not isinstance(msg, str) or len(msg)>1024:
        raise ValueError('invalid handshake')
    value = json.loads(msg)
    if not isinstance(value, dict):
        raise ValueError('invalid object')
    return value


def send(ws, **values):
    ws.send(json.dumps(values, separators=(',', ':')))


def authenticate(ws, pin, path, peer):
    hello = get_json(ws)
    key, commit = hello['key'], hello['commit']
    if peer is not None and peer['key'] != key:
        send(ws, state='revoked')
        raise ValueError('not paired')
    pub = public(key)
    challenge = secrets.token_hex(32)
    send(ws, state='challenge', nonce=challenge)
    proof = get_json(ws)
    nonce = proof['nonce']
    if not re.fullmatch('[a-f0-9]{64}', nonce) or hashlib.sha256(nonce.encode()).hexdigest()!=commit:
        raise ValueError('invalid commitment')
    transcript = '\n'.join(('lumi-v1',path,pin,key,challenge,nonce)).encode('ascii')
    pub.verify(base64.b64decode(proof['sig'],validate=True), transcript, ec.ECDSA(hashes.SHA256()))
    number = int.from_bytes(hashlib.sha256(transcript).digest()[:4],'big') % 1000000
    return key, f'{number:06d}'


def unpack(raw):
    if not isinstance(raw,bytes):
        raise ValueError('binary only')
    header, sep, audio = raw.partition(b'\n')
    if not sep or len(header)>1600 or len(audio)>bridge.MAX_AUDIO:
        raise ValueError('bad length')
    h = json.loads(header)
    if not isinstance(h,dict) or h.get('v')!=1 or h.get('op') not in (
        'idle','catalog','choose','micTest','decision','sync','onMac','audio','approve','approveVoice','cancel'):
        raise ValueError('unsupported')
    if audio and h['op'] not in ('audio','micTest') or len(audio)%2:
        raise ValueError('unexpected payload')
    return h, audio


class Host:
    def __init__(self, build, tell, default_thread, request_image, window):
        self.root = build/'lan'
        self.ssl, self.pin = identity(self.root)
        self.tell, self.default, self.image, self.window = tell, default_thread, request_image, window
        self.guard = threading.RLock()
        self.slots = threading.BoundedSemaphore(6)
        self.control, self.view, self.link, self.model = None, None, None, None
        self.current, self.viewkey, self.fallback = {}, '', ''
        self.offer, self.candidate, self.accepted = 0, '', ''
        self.next_notice = 0
        self.peer = self.load()
        self.package = bridge.RESOURCES/'updates/Lumi-TV.apk'
        if not self.package.exists():
            self.package = self.root.parent/'updates/Lumi-TV.apk'
        self.update = self.load_update()

    def load(self):
        try:
            return json.loads((self.root/'peer.json').read_bytes())
        except FileNotFoundError:
            return None

    def load_update(self):
        # Only a local, manually staged APK can be offered. Never follow a URL from the LAN.
        path = self.package
        try:
            number = int(path.with_suffix('.code').read_text())
            if 0 < number < 2**31 and 0 < path.stat().st_size <= MAX_UPDATE:
                return dict(code=number,sha=hashlib.sha256(path.read_bytes()).hexdigest(),size=path.stat().st_size)
        except (OSError,ValueError):
            pass
        return {}

    def tick(self):
        now = time.monotonic()
        command = self.root/'command'
        try:
            action = command.read_text().strip() if abs(time.time()-command.stat().st_mtime)<5 else ''
            command.unlink()
        except FileNotFoundError:
            action = ''
        with self.guard:
            if action=='forget':
                (self.root/'peer.json').unlink(missing_ok=True)
                self.peer = None
                self.offer = 0
                self.accepted = self.candidate = ''
                for sock in (self.control, self.view):
                    if sock:
                        sock.close_socket()
                self.control = self.view = None
                self.current = {}
                if self.link:
                    self.link.delivery = None
                    old, self.link = self.link, None
                    threading.Thread(target=old.close,daemon=True).start()
                self.tell('pair','clear')
                self.next_notice=0
            elif action=='open' and not self.peer and not self.candidate:
                self.offer = now+90
                self.tell('pair','open')
            elif action=='cancel' or (self.offer and now>self.offer):
                self.offer=0
                self.candidate = self.accepted = ''
                self.tell('pair','clear')
            elif self.candidate and action=='accept '+self.candidate:
                self.accepted = self.candidate
                self.tell('pair','accepted')
            if now>=self.next_notice:
                self.status()

    def status(self):
        state = 'waiting' if self.peer else 'unpaired'
        if self.control:
            state = 'view' if self.view else 'voice' if self.current.get('session') else 'ready'
        self.tell('status',state)
        self.next_notice = time.monotonic()+6

    def pair(self, ws, key, code):
        with self.guard:
            if self.peer or self.candidate or self.offer<=time.monotonic():
                raise ValueError('window closed')
            self.candidate = code
            self.tell('pair',code)
        confirmed=False
        try:
            send(ws,state='compare')
            while True:
                with self.guard:
                    if self.candidate!=code or time.monotonic()>=self.offer:
                        raise ValueError('expired')
                    if self.accepted==code and confirmed:
                        save_peer(self.root,key)
                        self.peer = self.load()
                        send(ws,state='paired')
                        return
                try:
                    if get_json(ws,.25).get('allow') is not True:
                        return
                    confirmed=True
                except TimeoutError:
                    pass
        finally:
            with self.guard:
                if self.candidate==code:
                    self.candidate=self.accepted=''
                    self.offer=0
                    self.tell('pair','clear')
                    self.status()

    def handle(self, ws):
        if not self.slots.acquire(False):
            return
        try:
            path = ws.request.path
            if not any(ipaddress.ip_address(ws.remote_address[0]) in net for net in LOCAL):
                return
            pairing = path=='/v1/pair'
            peer = self.peer
            if pairing:
                if peer or self.offer<=time.monotonic():
                    send(ws,state='closed')
                    return
            elif not peer:
                send(ws,state='revoked')
                return
            elif path not in ('/v1/link','/v1/view','/v1/update'):
                return
            key, code = authenticate(ws,self.pin,path,peer)
            if pairing:
                self.pair(ws,key,code)
                return
            if peer is not self.peer:
                return
            if path=='/v1/link':
                self.serve_link(ws,peer)
            elif path=='/v1/view':
                self.serve_view(ws,peer)
            elif self.update and self.control:
                send(ws,state='update',**self.update)
                with self.package.open('rb') as f:
                    while self.peer is peer and self.control:
                        chunk=f.read(65536)
                        if not chunk:
                            send(ws,state='end')
                            return
                        ws.send(chunk)
        except (ConnectionClosed,EOFError,OSError,ValueError,TypeError,KeyError,InvalidSignature):
            pass
        finally:
            self.slots.release()

    def deliver(self, ws, data):
        if self.control is ws:
            try:
                ws.send(data)
            except ConnectionClosed:
                pass

    def serve_link(self, ws, peer):
        with self.guard:
            if self.control or self.peer is not peer:
                return
            if not self.link:
                self.model = bridge.VoiceModel()
                self.link = bridge.Link(bridge.Dialogue(self.model),self.default(peer))
            link, model = self.link, self.model
            self.control = ws
            link.delivery = lambda data: self.deliver(ws,data)
        try:
            send(ws,state='ready',update=self.update)
            self.status()
            while self.control is ws:
                h, audio = unpack(ws.recv(timeout=20))
                if self.control is not ws:
                    break
                old,self.current = self.current,h
                if self.view and (h.get('desktop')!=self.viewkey or h.get('session')):
                    self.view.close_socket()
                if old.get('session')!=h.get('session'):
                    model.foreground(bool(h.get('session')))
                    self.status()
                link.process(h,audio)
        finally:
            with self.guard:
                if self.control is ws:
                    self.control=None
                    self.current={}
                    if self.view:
                        self.view.close_socket()
                    link.delivery=None
                    link.dialogue.clear('')
                    link.audio_target=None
                    link.threads.session=''
                    model.foreground(False)
                    self.status()

    def serve_view(self, ws, peer):
        send(ws,state='visit')
        key = get_json(ws)['desktop']
        with self.guard:
            h = self.current
            display = h.get('display',0)
            if (not self.control or self.peer is not peer or self.view or h.get('session')
                    or not bridge.UUID.fullmatch(key) or key!=h.get('desktop')
                    or type(display)!=int or not 0<=display<64):
                return
            self.view, self.viewkey = ws, key
            flow = self.window(h.get('avc') is True and os.getenv('LUMI_VIDEO')=='1' and self.fallback!=key)
        report = pull = retry = last = 0
        try:
            self.status()
            send(ws,state='stream')
            while self.control and self.view is ws and self.current.get('desktop')==key:
                pulse = ws.recv(timeout=3)
                if not isinstance(pulse,bytes) or len(pulse)!=8:
                    return
                magic,shown=struct.unpack('>II',pulse)
                if magic!=0x4c554d49:
                    return
                now=time.monotonic()
                room=flow.feedback(shown,now)
                if now>=report:
                    self.tell('display','wss',shown,flow.rate)
                    report=now+1
                if not room or now<retry or not flow.rate and now<pull:
                    continue
                if self.view is not ws or self.current.get('desktop')!=key:
                    return
                packet = self.image(key,display,flow.rate)
                size=struct.unpack_from('>i',packet)[0]
                if size==-5 and flow.rate:
                    self.fallback=key
                    return
                if size<=-2:
                    retry=now+1
                if size in (0,-1) and now-last<.7:
                    continue
                if self.view is not ws or not self.control or self.current.get('desktop')!=key:
                    return
                ws.send(packet)
                last, pull = now, now+.075
                if size>0:
                    flow.pending.append(now)
        except SystemExit:
            # A lost frame boundary invalidates the inherited host pipe.
            os._exit(2)
        except TimeoutError:
            if flow.rate:
                self.fallback=key
        finally:
            with self.guard:
                if self.view is ws:
                    self.view=None
                    self.viewkey=''
                    self.tell('stop')
                    self.status()


def run(*args):
    host=Host(*args)
    host.tell('identity',host.pin[:4].upper())
    logging.getLogger('websockets.server').disabled=True
    with serve(host.handle,'0.0.0.0',PORT,ssl=host.ssl,compression=None,origins=[None],
               open_timeout=5,close_timeout=1,max_size=bridge.MAX_AUDIO+1601,max_queue=3,
               ping_interval=6,ping_timeout=8,server_header=None) as server:
        threading.Thread(target=server.serve_forever,daemon=True).start()
        announce=None
        def stop(*_):
            raise SystemExit()
        signal.signal(signal.SIGTERM,stop)
        try:
            while True:
                if not announce or announce.poll() is not None:
                    announce=subprocess.Popen(['/usr/bin/dns-sd','-R','Lumi · '+host.pin[:4].upper(),
                         '_lumi._tcp','local',str(PORT),'v=1','pin='+host.pin],
                         stdin=subprocess.DEVNULL,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
                host.tick()
                time.sleep(.25)
        finally:
            if announce and announce.poll() is None:
                announce.terminate()
            if host.link:
                host.link.close()
