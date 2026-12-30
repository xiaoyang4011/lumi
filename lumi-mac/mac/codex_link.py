"""Local app-server client. The TV uses short-lived selection and approval keys."""
from pathlib import Path
import json
import os
import queue
import secrets
import shutil
import sqlite3
import subprocess
import threading
import time
import re
if __package__: from . import tv_text
else: import tv_text

DESKTOP = Path('/Applications/ChatGPT.app/Contents/Resources/codex-cli/CodexCLI.app/Contents/MacOS/codex')
CODEX = str(DESKTOP) if DESKTOP.is_file() else shutil.which('codex') or 'codex'
PAGE = 6
PREVIEW_CHARS = 48

class Problem(Exception):
    """Only display messages are allowed to reach the TV."""
    def __init__(self, message, notice=''):
        super().__init__(message)
        self.notice=notice


class ActiveWriter(Problem):
    """Only an explicit refusal of *this* resume can switch to the owner's queue."""


def rpc_problem(method, params, error):
    # Never put server-provided text, file names or identifiers on the TV.
    tid=params.get('threadId')
    if (method=='thread/resume' and tid and error.get('code')==-32600
            and error.get('message')==f'thread {tid} already has an active writer'):
        return ActiveWriter('会话已在 Mac 打开。', '会话已在 Mac 打开')
    if method=='thread/queue/add':
        return Problem('原会话无法接收这条消息，请在 Mac 检查队列。','消息未进入队列')
    if method=='thread/resume':
        return Problem('无法打开原会话，未发送。请在 Mac 检查该会话。','未发送，无法打开会话')
    if method=='turn/start':
        return Problem('原会话未接受这次提问，请在 Mac 查看。','原会话未接受提问')
    return Problem('无法读取 Codex 会话状态，请在 Mac 检查。','无法读取会话状态')


def token():
    return secrets.token_hex(16)


def clean(text, size=120):
    return ' '.join(str(text or '').split())[:size]


def preview(answer):
    """Only the opening of a final answer belongs in a cross-app notification."""
    value=tv_text.plain(answer)
    if not value or re.search(r'(?i)bearer\s|sk-|password\b|api[_ -]?key\b|密码|验证码|密钥|口令',value[:PREVIEW_CHARS+10]):
        return '任务已完成，打开会话查看'
    return value if len(value)<=PREVIEW_CHARS else value[:PREVIEW_CHARS].rstrip()+'…'


class Rpc:
    def __init__(self):
        self.events = queue.Queue()
        self.pending = {}
        self.n = 0
        self.lock = threading.RLock()
        self.proc = subprocess.Popen([CODEX, 'app-server', '--listen', 'stdio://'],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            cwd=Path.home(), start_new_session=True)
        threading.Thread(target=self._reader, daemon=True, name='tv-codex-read').start()
        try:
            self.call('initialize', dict(clientInfo=dict(name='living_room_tv', title='Lumi', version='1.0.0'),
                capabilities=dict(experimentalApi=True, optOutNotificationMethods=[
                    'item/commandExecution/outputDelta','item/reasoning/textDelta',
                    'item/reasoning/summaryTextDelta','item/agentMessage/delta','turn/diff/updated'])))
            self.send(dict(method='initialized',params={}))
        except Exception:
            self.close()
            raise

    def _reader(self):
        try:
            for row in self.proc.stdout:
                try:
                    msg = json.loads(row)
                except (ValueError, UnicodeDecodeError):
                    continue
                if 'method' in msg:
                    if msg['method'] in ('item/completed',
                          'turn/completed','turn/started','serverRequest/resolved','thread/status/changed') or 'id' in msg:
                        self.events.put(msg)
                else:
                    with self.lock:
                        wait = self.pending.pop(msg.get('id'),None)
                    if wait is not None:
                        wait.put(msg)
        finally:
            with self.lock:
                for wait in self.pending.values():
                    wait.put(None)
                self.pending.clear()
            self.events.put(None)

    def send(self, msg):
        with self.lock:
            try:
                self.proc.stdin.write(json.dumps(msg,ensure_ascii=False).encode()+b'\n')
                self.proc.stdin.flush()
            except (OSError,ValueError):
                raise Problem('Codex 本机连接已关闭。')

    def call(self, method, params, timeout=20):
        with self.lock:
            self.n += 1
            seq = self.n
            slot = self.pending[seq] = queue.Queue()
        try:
            self.send(dict(method=method, id=seq, params=params))
            reply=slot.get(timeout=timeout)
            if not reply:
                raise Problem('Codex 连接已断开，请先核对原会话，避免重复发送。','连接中断，请核对')
            if 'error' in reply:
                raise rpc_problem(method,params,reply['error'])
            return reply['result']
        except queue.Empty:
            raise Problem('Codex 响应超时，请先查看原会话，避免重复发送。')
        finally:
            with self.lock: self.pending.pop(seq,None)

    def close(self):
        try:
            self.proc.stdin.close()
            self.proc.wait(timeout=2)
        except (OSError,subprocess.TimeoutExpired):
            if self.proc.poll() is None: self.proc.terminate()


def status_of(thread, last):
    status = thread.get('status') or {}
    flags = status.get('activeFlags',[])
    if any(x in flags for x in ('waitingOnApproval','waitingOnUserInput')):
        return 'confirm'
    if status.get('type') == 'active' or last.get('status') == 'inProgress':
        return 'busy'
    # A second stdio client can report a live desktop turn as interrupted with no end time.
    if last.get('status') == 'interrupted' and not last.get('completedAt'):
        return 'external'
    return 'idle'


def saved_thread(tid):
    """Read just one active, persisted thread. An archived ID must not be reopened."""
    home=Path(os.getenv('CODEX_HOME') or Path.home()/'.codex')
    uri=(home/'state_5.sqlite').resolve().as_uri()+'?mode=ro'
    db=sqlite3.connect(uri,uri=True,timeout=1)
    try:
        return db.execute('SELECT cwd,sandbox_policy,model_provider FROM threads '
                          'WHERE id=? AND archived=0',(tid,)).fetchone()
    finally:
        db.close()


def check_owner_policy(info):
    """Resume normally returns the sandbox. A competing writer cannot get that response.
    Read only this selected thread's saved policy. Neither write nor unlock Codex state.
    """
    unknown=Problem('无法确认原会话的权限，未发送。请在 Mac 检查该会话。','未发送，请检查权限')
    try:
        row=saved_thread(info['id'])
        if not row or not row[0] or not info.get('cwd') or Path(row[0]).resolve()!=Path(info['cwd']).resolve():
            raise unknown
        if info.get('modelProvider')!=row[2]:
            raise unknown
        policy=json.loads(row[1])
        kind=policy.get('type')
        if kind in ('workspace-write','read-only'):
            return
        fs=policy.get('file_system') or {}
        if kind=='managed' and fs.get('type')=='restricted':
            for entry in fs.get('entries',[]):
                if entry.get('access')!='write': continue
                path=entry.get('path',{})
                if path.get('value')=='/' or (path.get('type')=='special' and path['value'].get('kind')=='root'):
                    raise unknown
            return
    except (sqlite3.Error,TypeError,ValueError,AttributeError,KeyError,OSError):
        raise unknown from None
    raise Problem('原会话没有可核对的受限权限，未发送。请先在 Mac 调整会话权限。','未发送，请检查权限')


def brief(thread):
    return dict(title=clean(thread.get('name') or thread.get('preview') or '未命名会话', 75),
                project=clean(Path(thread.get('cwd','')).name or 'Mac',26),
                when=time.strftime('%m/%d %H:%M',time.localtime(thread['updatedAt'])))


def safe_prompt(msg):
    """An actionable prompt with enumerated replies. Never approve future actions."""
    m=msg['method']
    p=msg.get('params',{})
    reject=dict(decision='decline')
    if m=='item/commandExecution/requestApproval':
        command=p.get('command') or ''
        cwd=p.get('cwd') or ''
        decisions=p.get('availableDecisions') or ['accept','decline']
        details='目录  '+cwd+'\n'+command
        safe=(bool(command.strip()) and bool(cwd) and not p.get('additionalPermissions') and not p.get('networkApprovalContext')
              and len(details)<=750 and 'accept' in decisions and 'decline' in decisions
              and not re.search(r'[\x00-\x08\x0b-\x1f\x7f\u202a-\u202e\u2066-\u2069]|(?i:password|api.key|bearer |authorization|secret|token[ =])',details))
        if safe:
            return ('运行这条命令？',details,[('拒绝',reject),('仅允许这一次',dict(decision='accept'))])
        if 'decline' not in decisions: reject=dict(decision='cancel')
        return ('命令需要确认','包含额外权限、敏感信息或过长命令。电视无法批准。',[('拒绝本次',reject)])
    if m=='item/fileChange/requestApproval':
        return ('文件修改需要确认','电视无法核对完整差异，不提供盲批。',[('拒绝修改',reject)])
    if m=='item/tool/requestUserInput':
        questions=p.get('questions') or []
        if len(questions)==1:
            q=questions[0]
            choices=q.get('options') or []
            if not q.get('isSecret') and 1<=len(choices)<=10 and len(q.get('question',''))<=650:
                pairs=[(clean(c['label'],120),{'answers':{q['id']:{'answers':[c['label']]}}}) for c in choices]
                if all(len(x['label'])<=120 for x in choices):
                    return ('请选择',q['question'],pairs)
        return ('需要补充信息','这道问题不支持电视选项，请在 Mac 上查看。',[('跳过问题',dict(answers={}))])
    if m=='item/permissions/requestApproval':
        return ('需要额外权限','请在 Mac 核对权限详情。',[('不授予权限',dict(permissions={},scope='turn'))])
    if m=='mcpServer/elicitation/request':
        return ('外部服务请求确认','此请求包含应用授权或表单。',[('拒绝请求',dict(action='decline'))])
    return (None,None,[])


class Catalog:
    def __init__(self, default_thread=None):
        self.default_thread=default_thread
        self.server=None
        self.pages=[None]
        self.choices={}
        self.lock=threading.RLock()

    def query(self, method, **params):
        with self.lock:
            if self.server is None or self.server.proc.poll() is not None:
                self.server=Rpc()
            return self.server.call(method,params)

    def page(self, page):
        with self.lock:
            if page==0: self.pages=[None]
            if not 0<=page<len(self.pages):
                raise Problem('列表已更新，请重新打开会话列表。')
            result=self.query('thread/list',archived=False,sortKey='updated_at',
                  limit=PAGE,cursor=self.pages[page],modelProviders=[],useStateDbOnly=True)
            self.pages=self.pages[:page+1]
            if result.get('nextCursor'): self.pages.append(result['nextCursor'])
            self.choices={}
            rows=[]
            for x in result['data']:
                if x.get('ephemeral') or x.get('parentThreadId') or x.get('attachedToThreadId'):
                    continue
                key=token()
                self.choices[key]=x['id']
                rows.append(dict(key=key, **brief(x)))
            return {'rows':rows,'page':page,'more':len(self.pages)>page+1}

    def lookup(self, key):
        if key not in self.choices: raise Problem('会话选择已过期，请刷新列表。')
        return self.choices[key]

    def read(self, tid):
        pinned=self.default_thread and self.default_thread.get('id')==tid
        if pinned:
            try:
                row=saved_thread(tid)
                if not row or row[0]!=self.default_thread['cwd']:
                    raise Problem('默认会话已归档、移除或变更目录，请手动选择会话。')
            except (sqlite3.Error,OSError,KeyError):
                raise Problem('无法核对默认会话，请手动选择会话。') from None
        result=self.query('thread/read',threadId=tid,includeTurns=False)['thread']
        if (result['id']!=tid or result.get('ephemeral') or result.get('parentThreadId')
                or result.get('attachedToThreadId') or (pinned and result.get('cwd')!=self.default_thread['cwd'])):
            raise Problem('目标会话不匹配，请重新选择。')
        return result

    def last(self, tid):
        data=self.query('thread/turns/list',threadId=tid,limit=1,itemsView='notLoaded',
                        sortDirection='desc')['data']
        return data[0] if data else {}

    def summary(self, tid, last):
        if not last: return ''
        result=self.query('thread/items/list',threadId=tid,turnId=last['id'],limit=24,sortDirection='desc')
        for entry in result['data']:
            it=entry.get('item',entry)
            if it.get('type')=='agentMessage' and it.get('phase')!='commentary' and it.get('text'):
                return tv_text.source(it['text'])
        return ''

    def close(self):
        if self.server is not None: self.server.close()


class Task:
    """Own one TV-initiated turn only. Progress and requests outlive the Android activity."""
    def __init__(self, parent, target, tid, question, envelope, spoken):
        self.parent, self.target, self.tid = parent,target,tid
        self.question,self.envelope,self.spoken = question,envelope,spoken
        self.turn=''
        self.pending={}
        self.rpc=None
        self.started=False
        self.answer=''
        self.ended=False
        self.failure_notice=''

    def acknowledge(self,turn_id):
        self.turn=turn_id
        self.started=True
        self.parent.emit(dict(**self.envelope,kind='accepted',value='已发送到原会话'))
        self.parent.sync()

    def queue_on_owner(self, original, previous):
        """The app still owns an idle thread. Let that writer consume exactly one input."""
        cat=self.parent.catalog
        info=cat.read(self.tid)
        if (info.get('id')!=self.tid or info.get('canAcceptDirectInput') is False
                or info.get('attachedToThreadId') or not original.get('cwd')
                or info.get('cwd')!=original.get('cwd')
                or info.get('modelProvider')!=original.get('modelProvider')):
            raise Problem('原会话或项目已变化，请重新选择。','未发送，请重选会话')
        check_owner_policy(info)
        waiting=self.rpc.call('thread/queue/list',dict(threadId=self.tid,limit=1))
        if waiting['data']:
            raise Problem('原会话还有排队消息，未重复发送。请先在 Mac 查看。','未发送，已有排队消息')
        last=cat.last(self.tid)
        if status_of(info,last)!='idle' or last.get('id')!=previous.get('id'):
            raise Problem('Mac 会话已更新，未发送。请核对最新回复后再试。','未发送，会话已更新')
        if self.parent.target!=self.target:
            raise Problem('已切换会话，未发送。')
        client=self.envelope['id']
        # No auto-retry on timeout, disconnect or ambiguous delivery.
        entry=self.rpc.call('thread/queue/add',dict(threadId=self.tid,clientUserMessageId=client,
                    input=[dict(type='text',text=self.question)]))['queuedSubmission']
        uncertain=Problem('未确认消息状态，请在 Mac 查看原会话和队列，避免重复发送。','请先核对消息状态')
        if not entry.get('id') or entry.get('clientUserMessageId')!=client:
            raise uncertain
        self.follow_owner(client,previous.get('id'))

    def follow_owner(self,client,previous_id):
        # The owner's events are private to its connection. Match a persisted user item
        # by client ID, then follow only that turn even if subsequent turns arrive.
        until=time.monotonic()+36
        seen_at=time.monotonic()
        prompt=False
        while True:
            if self.parent.closed.wait(1 if not self.started else 2):
                raise Problem('连接已关闭，请在 Mac 查看原会话。')
            rows=self.rpc.call('thread/turns/list',dict(threadId=self.tid,itemsView='notLoaded',
                              sortDirection='desc',limit=6))['data']
            if not self.started:
                for t in rows:
                    if t['id']==previous_id:break
                    items=self.rpc.call('thread/items/list',dict(threadId=self.tid,turnId=t['id'],
                                        limit=12,sortDirection='asc'))['data']
                    contents=[entry.get('item',entry) for entry in items]
                    if any(i.get('type')=='userMessage' and i.get('clientId')==client for i in contents):
                        self.acknowledge(t['id'])
                        break
                if not self.started:
                    if time.monotonic()>=until:
                        raise Problem('已进入 Mac 队列，尚未确认启动。请先查看原会话，避免重复发送。','已排队，请在 Mac 核对')
                    continue
            turn=next((t for t in rows if self.turn==t['id']),None)
            if not turn:
                raise Problem('已发送，未能核对这轮回复。请在 Mac 查看原会话。','已发送，请在 Mac 查看')
            if turn.get('status')=='completed':
                self.answer=self.parent.catalog.summary(self.tid,turn) or '这轮任务已完成。'
                return
            if turn.get('status')=='failed' or (turn.get('status')=='interrupted' and turn.get('completedAt')):
                raise Problem('已发送，这轮任务已停止或失败。请在 Mac 查看详情。','任务已停止或失败')
            if time.monotonic()-seen_at>12:
                seen_at=time.monotonic()
                state=status_of(self.parent.catalog.read(self.tid),turn)
                if state=='confirm' and not prompt:
                    self.parent.note(self.target,'confirm','请在 Mac 上处理确认')
                    prompt=True
                elif state!='confirm' and prompt:
                    prompt=False
                    self.parent.note(self.target,'resolved','')

    def ask(self,msg):
        label,description,choices=safe_prompt(msg)
        if not choices:
            # No hidden tool invocation, blanket permission, or session-wide grant.
            self.rpc.send(dict(id=msg['id'],error={'code':-32601,'message':'Unsupported request in TV client'}))
            return
        request=token()
        options=[{'key':token(),'label':k} for k,_ in choices]
        payload={'request':request,'label':label,'question':description,
                 'options':options,'confirm':msg['method'].endswith('/requestApproval')}
        with self.parent.lock:
            self.pending[request]=(msg['id'],payload,{o['key']:choices[i][1] for i,o in enumerate(options)})
        self.parent.note(self.target,'confirm','需要你确认' if payload['confirm'] else '需要你选择')

    def prompt_changed(self):
        self.parent.note(self.target,'confirm' if self.pending else 'resolved',
                         '还有请求待处理' if self.pending else '')

    def reply(self,request,choice):
        with self.parent.lock:
            entry=self.pending.get(request)
            if entry is None or choice not in entry[2] or self.ended:
                raise Problem('这项请求已经失效。')
            self.rpc.send({'id':entry[0],'result':entry[2][choice]})
            self.pending.pop(request)
        self.prompt_changed()

    def event(self,msg):
        p=msg.get('params') or {}
        m=msg.get('method')
        if p.get('threadId')!=self.tid: return
        if p.get('turnId') and p['turnId']!=self.turn: return
        if 'id' in msg:
            self.ask(msg)
        elif m=='serverRequest/resolved':
            with self.parent.lock:
                for key,(rid,_,_) in list(self.pending.items()):
                    if rid==p.get('requestId'):
                        self.pending.pop(key,None)
                        self.prompt_changed()
        elif m=='item/completed':
            item=p.get('item',{})
            if item.get('type')=='agentMessage' and item.get('phase')!='commentary' and item.get('text'):
                self.answer=tv_text.source(item['text'])
        elif m=='turn/completed' and p.get('turn',{}).get('id')==self.turn:
            if p['turn'].get('status')!='completed':
                raise Problem('这轮任务已停止或遇到错误，请在 Mac 查看详情。')
            return True
        return False

    def run(self):
        error=''
        try:
            # Recheck from the read-only catalog *before* loading the thread for writing.
            info=self.parent.catalog.read(self.tid)
            previous=self.parent.catalog.last(self.tid)
            if status_of(info,previous)!='idle':
                raise Problem('Mac 正在处理此会话。本次未发送，完成后可继续。','未发送，原会话忙')
            self.rpc=Rpc()
            try:
                loaded=self.rpc.call('thread/resume',dict(threadId=self.tid,excludeTurns=True),timeout=40)
            except ActiveWriter:
                self.queue_on_owner(info,previous)
                return
            live=loaded['thread']
            if live.get('id')!=self.tid or live.get('canAcceptDirectInput') is False or live['status']['type']=='active':
                raise Problem('原会话暂不接受输入，本次未发送。')
            if not info.get('cwd') or Path(loaded['cwd']).resolve()!=Path(info['cwd']).resolve():
                raise Problem('原会话的目录已变化，本次未发送。请在 Mac 上检查。')
            if loaded.get('sandbox',{}).get('type') in ('dangerFullAccess','externalSandbox'):
                raise Problem('此会话允许无限制访问，请先在 Mac 调整会话权限。')
            current=self.parent.catalog.read(self.tid)
            last=self.parent.catalog.last(self.tid)
            if status_of(current,last)!='idle' or last.get('id')!=previous.get('id'):
                raise Problem('会话已在 Mac 开始处理，本次未重复提交。','未发送，会话已更新')
            if self.parent.target!=self.target:
                raise Problem('已切换会话，未发送。')
            started=self.rpc.call('turn/start',dict(threadId=self.tid,
                input=[dict(type='text',text=self.question)],clientUserMessageId=self.envelope['id']),timeout=35)
            self.acknowledge(started['turn']['id'])
            while True:
                msg=self.rpc.events.get()
                if msg is None: raise Problem('Codex 连接已结束，请核对原会话。')
                if self.event(msg): break
            if not self.answer:
                self.answer=self.parent.catalog.summary(self.tid,{'id':self.turn}) or '这轮任务已完成。'
        except Problem as e:
            error=str(e)
            self.failure_notice=e.notice
        except Exception:
            error='本机会话连接失败，请核对 Mac 上的任务状态。'
        finally:
            with self.parent.lock:
                self.pending.clear()
                self.ended=True
            self.parent.finished(self, error)
            if self.rpc: self.rpc.close()


class Threads:
    def __init__(self, emit, default_thread=None):
        self.emit=emit
        self.catalog=Catalog(default_thread)
        self.default_pending=default_thread is not None
        self.lock=threading.RLock()
        self.target=''
        self.tid=''
        self.title={}
        self.result=''
        self.state='idle'
        self.stamp=None
        self.path=None
        self.jobs={}
        self.last_terminal=''
        self.closed=threading.Event()
        self.session=''
        self.monitor=threading.Thread(target=self.watch,daemon=True,name='tv-thread-observer')
        self.monitor.start()

    def selected(self):
        job=self.jobs.get(self.tid)
        return job if job and not job.ended else None

    def snapshot(self):
        with self.lock:
            job=self.selected()
            first=next(iter(job.pending.values()),None) if job else None
            return dict(target=self.target, **self.title, state=('confirm' if first else 'busy') if job else self.state,
                        prompt=first[1] if first else None, value=self.result if not job else '')

    def note(self,target,kind,value):
        with self.lock:
            if self.target!=target or not target: return
            if kind not in ('done','error','confirm','resolved'): return
            if self.selected() and self.selected().pending and kind not in ('confirm','error'): return
            if kind=='done': value=preview(value)
            self.emit(dict(v=1,kind='notice',session='',id=token(),target=target,
                            level=kind,value=value,created=int(time.time())))
            self.sync()

    def sync(self):
        if self.session:
            self.emit(dict(v=1,kind='context',session=self.session,id=token(),**self.snapshot()))

    def attach(self,session):
        self.session=session
        if not session: return
        if self.default_pending:
            # No fallback by title or recency. A manual choice (including temporary
            # Q&A) wins for the lifetime of the Mac bridge, even across reconnects.
            try:
                self.select(self.catalog.default_thread['id'])
            except (Problem, OSError, KeyError, TypeError, ValueError):
                self.sync()
                self.emit(dict(v=1,kind='tip',session=session,id=token(),
                    value='默认会话不可用，请手动选择会话或临时问答。'))
                return
        self.sync()

    def choose(self,key):
        if not key:
            with self.lock:
                self.default_pending=False
                self.target=self.tid=self.result=''
                self.title={}
                self.path=None
                self.state='idle'
                self.last_terminal=''
            return self.snapshot()
        return self.select(self.catalog.lookup(key))

    def select(self,tid):
        thread=self.catalog.read(tid)
        last=self.catalog.last(tid)
        state=status_of(thread,last)
        text=self.catalog.summary(tid,last) if state=='idle' else ''
        path=Path(thread.get('path') or '')
        title=brief(thread)
        with self.lock:
            self.tid=tid
            job=self.selected()
            self.target=job.target if job else token()
            self.title=title
            self.default_pending=False
            self.state=state
            self.result=text
            self.last_terminal=last.get('id','') if state=='idle' else ''
            self.path=path if path.is_file() else None
            self.stamp=self.signature()
        return self.snapshot()

    def send(self,h,question):
        with self.lock:
            self.require_target(h)
            if not self.target or not self.tid: raise Problem('请重新选择会话。')
            if self.selected(): raise Problem('正在处理上一轮，请等待或查看待确认事项。')
            job=Task(self,self.target,self.tid,question,
                dict(v=1,id=h['id'],session=h['session'],target=self.target),h['op']=='approveVoice')
            self.state='busy'
            self.result=''
            self.jobs[self.tid]=job
            threading.Thread(target=job.run,daemon=True,name='tv-thread-turn').start()

    def require_target(self,h):
        if h.get('target','')!=self.target:
            raise Problem('会话已切换，请核对目标后重新说话。')
        if self.default_pending:
            raise Problem('默认会话不可用，本次未发送。请手动选择会话或临时问答。')

    def decide(self,h):
        with self.lock:
            self.require_target(h)
            job=self.selected()
            if not job: raise Problem('请求已处理或失效。')
            job.reply(h.get('request'),h.get('choice'))

    def finished(self,job,error):
        with self.lock:
            if self.jobs.get(job.tid) is job: self.jobs.pop(job.tid)
            if self.target!=job.target: return
            self.state='idle'
            self.result=error or job.answer
            self.stamp=self.signature()
            if job.turn: self.last_terminal=job.turn
            same=self.session==job.envelope['session']
            if error and same:
                # Clear the foreground spinner before showing the independent TV notification.
                self.emit(dict(**job.envelope,kind='error',value=self.result))
            self.note(job.target,'error' if error else 'done',
                      (job.failure_notice or '请打开会话核对') if error else job.answer)
            if not error and same:
                self.emit(dict(**job.envelope, kind='answer',value=self.result),job.spoken)

    def signature(self):
        if self.path:
            try:
                st=self.path.stat()
                return st.st_mtime_ns,st.st_size
            except OSError: pass
        return None

    def watch(self):
        # Only the selected thread, never iterate over other threads' histories.
        while not self.closed.wait(2.5):
            try:
                self.observe()
            except (Problem,OSError,ValueError,KeyError): pass

    def observe(self):
        with self.lock:
            tid,target,prior=self.tid,self.target,self.state
            terminal=self.last_terminal
            sig=self.signature()
            if not tid or self.selected() or (prior=='idle' and sig and sig==self.stamp): return
        info=self.catalog.read(tid)
        last=self.catalog.last(tid)
        state=status_of(info,last)
        turn=last.get('id','')
        status=last.get('status')
        finished=(state=='idle' and turn and turn!=terminal and status in ('completed','failed','interrupted'))
        text=self.catalog.summary(tid,last) if finished and status=='completed' else ''
        with self.lock:
            if self.target!=target or self.selected() or self.last_terminal!=terminal: return
            self.stamp=sig
            self.state=state
            if finished:
                self.last_terminal=turn
                if status=='completed':
                    self.result=text or '任务已完成。'
                    self.note(target,'done',self.result)
                else:
                    self.result='这轮任务已停止或失败，请在 Mac 查看。'
                    self.note(target,'error','任务已停止或失败')
            elif state!=prior:
                if state=='confirm': self.note(target,'confirm','请在 Mac 上处理确认')
                elif prior=='confirm': self.note(target,'resolved','')
                else: self.sync()

    def close(self):
        self.closed.set()
        self.catalog.close()
        for job in list(self.jobs.values()):
            if job.rpc: job.rpc.close()
