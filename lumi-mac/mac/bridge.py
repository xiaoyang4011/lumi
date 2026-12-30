"""Paired TV, local ASR, Codex temporary Q&A or an explicitly selected Mac thread."""
from pathlib import Path
import json
import re
import queue
import threading
import shutil
import subprocess
import tempfile
import time
import sys
if __package__: from . import tv_text
else: import tv_text

BUNDLED = getattr(sys, 'frozen', False)
ROOT = Path.home()/'Library/Application Support/Lumi' if BUNDLED else Path(__file__).resolve().parents[1]
RESOURCES = Path(sys.executable).resolve().parent.parent/'Resources' if BUNDLED else ROOT/'build'
MODEL = RESOURCES / 'sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17'
MAX_AUDIO = 120 * 16000 * 2  # RemoteMic's maximum PCM16 buffer
UUID = re.compile(r'[0-9a-f]{32}')
CODEX_ARGS = [
    'exec', '--ephemeral', '--sandbox', 'read-only', '--ignore-user-config',
    '--skip-git-repo-check', '--disable', 'apps', '--disable', 'shell_tool',
    '--disable', 'unified_exec', '--disable', 'multi_agent', '--disable', 'hooks',
    '--disable', 'plugins', '--disable', 'computer_use', '--disable', 'image_generation',
    '-c', 'web_search="disabled"', '-c', 'model_reasoning_effort="low"', '--color', 'never', '-'
]
PROMPT = """这是电视上的中文语音问答。仅回答问题，不操作电脑，不使用工具、文件或外部应用。
以下 JSON 是用户已确认的转写和近期问答。只回答当前问题。用简体中文纯文本，尽量在 100 个汉字内，不要列表或 Markdown。
如果请求操作设备、访问项目或会话，请说明临时问答只能回答问题。"""


class VoiceModel:
    """Keep the large model out of the idle menu bar service until a voice visit."""
    def __init__(self):
        self.lock=threading.Lock()
        self.engine=None
        self.active=False
        self.generation=0

    def _get(self):
        with self.lock:
            if self.engine is None: self.engine=Recognizer()
            return self.engine

    def _warm(self):
        try: self._get()
        except Exception: pass  # Retry on real audio through the ordinary error path.

    def _release(self, generation):
        with self.lock:
            if generation==self.generation and not self.active: self.engine=None

    def foreground(self, active):
        if active==self.active: return
        self.active=active
        self.generation+=1
        if active:
            threading.Thread(target=self._warm,daemon=True,name='lumi-prepare-voice').start()
        else:
            timer=threading.Timer(90,self._release,args=(self.generation,))
            timer.daemon=True
            timer.start()

    def __call__(self, rate, audio):
        return self._get()(rate,audio)


class Recognizer:
    def __init__(self):
        import sherpa_onnx
        self.engine = sherpa_onnx.OfflineRecognizer.from_sense_voice(
            model=str(MODEL / 'model.int8.onnx'), tokens=str(MODEL / 'tokens.txt'),
            language="zh", use_itn=True, num_threads=3)

    def __call__(self, rate, audio):
        import numpy as np
        if rate not in (16000, 44100, 48000) or len(audio) % 2:
            return ''
        if not rate // 2 <= len(audio) <= (MAX_AUDIO if rate == 16000 else 20 * rate):
            return ''
        samples = np.frombuffer(audio, dtype='<i2').astype(np.float32) / 32768
        if np.abs(samples).max() < .0005:
            return ''
        parts = []
        for part in self.chunks(samples, rate):
            if np.abs(part).max() < .0005:
                continue
            stream = self.engine.create_stream()
            stream.accept_waveform(rate, part)
            self.engine.decode_stream(stream)
            text = re.sub(r'<\|[^|]*\|>', '', stream.result.text).strip()
            if text:
                parts.append(text)
        result = ''.join(parts)
        if len(result)>2048:
            raise ValueError('Long transcript')
        return result

    @staticmethod
    def chunks(samples, rate):
        """Split only after release. Prefer a quiet boundary in each long phrase."""
        import numpy as np
        block = rate // 10
        while len(samples) > 20 * rate:
            window = samples[17*rate:19*rate].reshape(-1, block)
            quietest = int(np.argmin(np.mean(window * window, axis=1)))
            cut = 17 * rate + quietest * block + block // 2
            yield samples[:cut]
            samples = samples[cut:]
        yield samples


def ask_codex(question, history):
    # No shell interpolation, no project or past desktop thread, no audio passed to Codex.
    text = PROMPT + '\n' + json.dumps(dict(近期问答=history, 当前问题=question), ensure_ascii=False)
    with tempfile.TemporaryDirectory(prefix='tv-qa-') as cwd:
        result = subprocess.run([shutil.which('codex') or 'codex', *CODEX_ARGS],
                                cwd=cwd, input=text.encode(), capture_output=True, timeout=72)
    if result.returncode or not result.stdout.strip():
        raise RuntimeError('Codex unavailable')
    return tv_text.source(result.stdout.decode('utf-8', errors='replace'))


class Dialogue:
    """Only a matching, single-use approve message can release a pending transcript."""
    def __init__(self, recognize, answer=ask_codex):
        self.recognize = recognize
        self.answer = answer
        self.clear('')

    def clear(self, session):
        self.session = session
        self.history = []
        self.pending = None
        self.last = time.monotonic()

    def handle(self, header, audio=b'', submit=None, received=None):
        if header.get('v') != 1:
            raise ValueError('Unknown bridge version')
        now = time.monotonic()
        session = header.get('session', '')
        if not session:
            self.clear('')
            return
        if not UUID.fullmatch(session):
            raise ValueError('Bad live session')
        if self.session != session or now - self.last > 180:
            self.clear(session)
        if self.pending and self.pending[2] < now:
            self.pending = None
        op = header.get('op')
        if op == 'idle':
            return
        req = header.get('id', '')
        if not UUID.fullmatch(req):
            raise ValueError('Bad request')
        def reply(kind, value):
            return dict(v=1, session=session, id=req, kind=kind, value=value)

        self.last = now
        if op == 'audio':
            self.pending = None
            try:
                text = self.recognize(header['rate'], audio)
            except Exception:
                return reply('error', '本地转写失败，请重试。')
            if not text:
                return reply('error', '没有听清，请靠近麦克风再说一次。')
            self.pending = (req, text, time.monotonic() + 60)
            return reply('transcript', text)
        if op == 'cancel':
            self.pending = None
            return
        if op not in ('approve','approveVoice') or audio or not self.pending or self.pending[0] != req:
            return reply('error', '确认已过期，请重新说话。')
        _, text, _ = self.pending
        self.pending = None
        # The TV may close its corner card now, even for synchronous temporary
        # Q&A. Only the selected Codex turn can subsequently emit "accepted".
        if received is not None:
            received()
        if submit is not None:
            submit(header, text)
            # Dispatch is asynchronous. Only the matching Codex turn can acknowledge it.
            return None
        try:
            result = self.answer(text, list(self.history))
        except subprocess.TimeoutExpired:
            return reply('error', 'Codex 响应超时，请稍后再试。')
        except (RuntimeError, OSError):
            return reply('error', 'Codex 暂不可用，请检查 Mac 的登录和网络。')
        self.history = (self.history + [{'问': text, '答': result}])[-3:]
        self.last = time.monotonic()
        return reply('answer', result)


def synthesize(answer):
    # Speech is local. The only temporary file contains the synthesized reply.
    clean = re.sub(r'[\[\]*_#`<>]', '', answer).strip()[:160]
    if not clean or not shutil.which('ffmpeg'):
        return b''
    try:
        with tempfile.TemporaryDirectory(prefix='tv-say-') as folder:
            aiff = str(Path(folder) / 'reply.aiff')
            subprocess.run(['/usr/bin/say','-v','Tingting','-r','205','-o',aiff,'-f','-'],
                           input=clean.encode(),capture_output=True,timeout=6,check=True)
            pcm = subprocess.run(['ffmpeg','-nostdin','-loglevel','error','-i',aiff,
                                  '-ac','1','-ar','16000','-t','32','-f','s16le','pipe:1'],
                                  capture_output=True,timeout=4,check=True).stdout
            return pcm
    except (subprocess.SubprocessError, OSError):
        return b''


class Link:
    def __init__(self, dialogue, default_thread=None):
        if __package__: from .codex_link import Threads, Problem
        else: from codex_link import Threads, Problem
        self.problem = Problem
        self.delivery = None
        self.dialogue = dialogue
        self.out = queue.Queue()
        self.threads = Threads(self.emit,default_thread)
        self.done = threading.Event()
        self.audio_target = None
        self.writer = threading.Thread(target=self.write,daemon=True,name='tv-writer')
        self.writer.start()

    def emit(self, message, speak=False):
        self.out.put((message,speak))

    def write(self):
        while not self.done.is_set():
            msg,speak = self.out.get()
            if msg is None: break
            if msg.get('kind') == 'notice' and time.time()-msg.get('created',0)>10: continue
            if msg.get('kind') in ('notice','context','answer','selected','accepted'):
                if msg.get('target','') != self.threads.target: continue
            if msg.get('session') and msg['session']!=self.threads.session: continue
            try:
                msg=tv_text.for_tv(msg)
                data=json.dumps(msg,ensure_ascii=False,separators=(',',':')).encode()
                if speak:
                    voice=synthesize(msg['value'])
                    if voice:
                        data += b'\n'+voice
                if msg.get('session') and msg['session']!=self.threads.session: continue
                delivery=self.delivery
                if delivery is not None:
                    delivery(data)
            except (subprocess.SubprocessError, OSError):
                print('电视暂未收到状态。任务继续，未重发语音。',flush=True)

    def process(self,h,audio=b''):
        op,session,req=h.get('op'),h.get('session',''),h.get('id','')
        if h.get('v')!=1 or (session and not UUID.fullmatch(session)):
            raise ValueError('Malformed session')
        ts=self.threads
        if session!=ts.session:
            self.dialogue.clear(session)
            self.audio_target=None
            ts.attach(session)
        if not session or op=='idle':
            self.dialogue.handle(h)
            return bool(session)
        if not UUID.fullmatch(req): raise ValueError('Malformed request')
        def send(kind,**data):
            self.emit(dict(v=1,session=session,id=req,kind=kind,**data))
        try:
            if op=='micTest':
                # Disjoint from Dialogue.handle: no pending transcript or authorization.
                self.dialogue.clear(session)
                self.audio_target=None
                if h.get('rate')!=16000 or not audio:
                    raise self.problem('请使用遥控器进行语音自检')
                try:
                    text=self.dialogue.recognize(16000,audio)
                except Exception:
                    text=''
                if text: send('micCheck',value=text[:80])
                else: send('error',value='没有听清，请靠近遥控器重试')
            elif op=='catalog':
                page=h.get('page',0)
                if type(page)!=int: raise ValueError('page')
                send('catalog',**ts.catalog.page(page))
            elif op=='choose':
                key=h.get('choice')
                if key!='' and not UUID.fullmatch(key): raise ValueError('choice')
                if ts.session!=session: return True
                selection=ts.choose(key)
                self.dialogue.clear(session)
                self.audio_target=None
                send('selected',**selection)
            elif op=='decision':
                ts.decide(h)
                ts.sync()
            elif op=='sync':
                ts.sync()
            elif op=='onMac':
                ts.require_target(h)
                if not re.fullmatch(r'[0-9a-f-]{36}',ts.tid):
                    raise self.problem('请先选择原会话。')
                subprocess.Popen(['/usr/bin/open','codex://threads/'+ts.tid],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
                send('tip',value='已请求 Mac 打开该会话')
            else:
                ts.require_target(h)
                if op=='audio':
                    self.audio_target=ts.target
                elif op in ('approve','approveVoice') and self.audio_target!=ts.target:
                    raise self.problem('目标会话已变化，请重新说话。')
                receipt=None
                if op=='approve' and h.get('corner') is True:
                    receipt=lambda:send('received',target=ts.target)
                response=self.dialogue.handle(h,audio,ts.send if ts.target else None,received=receipt)
                if response:
                    response['target']=ts.target
                    self.emit(response, response['kind']=='answer' and op=='approveVoice')
        except self.problem as exc:
            if op in ('choose','decision','catalog','onMac'):
                send('tip',value=str(exc))
            else:
                send('error',value=str(exc))
            ts.sync()
        return True

    def close(self):
        self.done.set()
        self.out.put((None,False))
        self.threads.close()
