"""LumiLink entry point and local frame transport for the macOS menu app."""
from pathlib import Path
import fcntl
import json
import os
import re
import select
import struct
import sys
import time

if __package__:
    from . import bridge, lan
else:
    import bridge, lan

BUILD = bridge.ROOT / 'build'
MAX_FRAME = 3_000_000


def tell(*args):
    print('LUMI', *args, flush=True)


def io_until(fd, count, seconds=2.5, *, into=None):
    """Read exactly one header or payload from the menu app within the deadline."""
    end=time.monotonic()+seconds
    buf=into if into is not None else bytearray(count)
    view=memoryview(buf)
    pos=0
    while pos<count:
        left=end-time.monotonic()
        if left<=0 or not select.select([fd],[],[],left)[0]:
            raise TimeoutError()
        try:
            n=os.readv(fd,[view[pos:pos+65536]])
        except BlockingIOError:
            continue
        if not n:
            raise EOFError()
        pos+=n
    return buf


def request_image(key, number, rate=0):
    if rate: tell('frame',key,number,rate)
    else: tell('frame',key,number)
    try:
        header=io_until(0,8)
        size,displays=struct.unpack('>ii',header)
        if not -5<=size<=MAX_FRAME or not 1<=displays<=64:
            raise EOFError()
        if size<=0: return header
        packet=bytearray(size+8)
        packet[:8]=header
        io_until(0,size,into=memoryview(packet)[8:])
        return packet
    except (EOFError,TimeoutError,OSError):
        # A broken private pipe cannot safely be resynchronized. Restart the child.
        raise SystemExit(2)


class DeliveryWindow:
    """Bound the compressed dependency chain. Adapt before the next frame is encoded."""
    def __init__(self, video):
        self.limit=4 if video else 2
        self.rate=30 if video else 0
        self.pending=[]
        self.shown=None
        self.adjusted=0

    def feedback(self,shown,now):
        if self.shown is None: self.shown=shown
        delta=shown-self.shown
        if not 0<=delta<=len(self.pending): raise ValueError('bad display counter')
        self.shown=shown
        lag=now-self.pending[0] if self.pending else 0
        del self.pending[:delta]
        if self.pending and now-self.pending[0]>2.0: raise TimeoutError('no decoded frames')
        if self.rate:
            if (lag>.150 or len(self.pending)>=self.limit) and now-self.adjusted>.5:
                self.rate=max(6,self.rate*2//3)
                self.adjusted=now
            elif delta and lag<.095 and now-self.adjusted>2.5:
                self.rate=min(30,self.rate+3)
                self.adjusted=now
        return len(self.pending)<self.limit


def _thread_binding(config, item):
    if (item['uid']==config['uid'] and re.fullmatch(
            r'[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}',item['id'])
            and Path(item['cwd']).is_absolute()):
        return dict(id=item['id'],cwd=item['cwd'])
    return {}


def default_thread(config):
    """Only use a default conversation bound to the paired TV."""
    try:
        return _thread_binding(config,json.loads((BUILD/'default-thread.json').read_text()))
    except FileNotFoundError:
        return None
    except (ValueError, KeyError, TypeError, OSError):
        pass
    # Explicitly configured but unavailable. Require a manual choice.
    return {}


def run():
    lock=(BUILD/'bridge-5048.lock').open('a')
    try:
        fcntl.flock(lock, fcntl.LOCK_EX|fcntl.LOCK_NB)
    except BlockingIOError:
        tell('status','busy')
        time.sleep(9)
        return
    lan.run(BUILD, tell, default_thread, request_image, DeliveryWindow)


if __name__=='__main__':
    if sys.argv[1:] == ['self-test']:
        bridge.Recognizer()
        print('Local speech engine ready')
    elif len(sys.argv) == 1:
        run()
    else:
        raise SystemExit('Usage: LumiLink [self-test]')
