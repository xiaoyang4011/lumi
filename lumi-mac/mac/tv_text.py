"""Convert assistant Markdown to plain TV text plus a small allowlist of native styles.

No HTML, images, or link destinations are sent to a browser. Ranges are UTF-16
code units for Android, even when a line contains supplementary emoji.
"""
import re
from markdown_it import MarkdownIt
from markdown_it.rules_inline import emphasis
from markdown_it.tree import SyntaxTreeNode

MAX_SOURCE = 16384
MAX_VISIBLE = 4096
MAX_STYLES = 320
# Mac file links and unescaped spaces in local paths can be left as literal
# text by CommonMark. Keep only the caption. Never resolve or fetch the file.
_LOCAL_LINK = re.compile(r'!?\[([^\]\n]{0,256})\]\((?:file:///|/)(?:[^()\n]|\([^()\n]*\))*\)')


def _emphasis(state, silent):
    # Allow Chinese text immediately beside a bold, quoted phrase, e.g.
    # 打开**「会话详情」**查看. Work on delimiters, never on code or escaped stars.
    start = state.pos
    if not emphasis.tokenize(state, silent):
        return False
    if state.src[start:state.pos] == '**':
        before = state.src[start-1] if start else ' '
        after = state.src[state.pos] if state.pos < state.posMax else ' '
        for delim in state.delimiters[-2:]:
            if '\u3400' <= before <= '\u9fff' and not after.isspace():
                delim.open = True
            if '\u3400' <= after <= '\u9fff' and not before.isspace():
                delim.close = True
    return True


_parser = MarkdownIt('commonmark', {'html': False, 'maxNesting': 20}).enable(['strikethrough', 'table'])
_parser.inline.ruler.at('emphasis', _emphasis)


def source(value):
    # Preserve indentation and newlines until the parser has seen the whole answer.
    value = str(value or '').strip('\r\n')
    return value if len(value) <= MAX_SOURCE else value[:MAX_SOURCE] + '…'


class _Body:
    def __init__(self):
        self.parts = []
        self.styles = []
        self.length = 0

    def style(self, start, kind):
        if start < self.length and len(self.styles) < MAX_STYLES:
            self.styles.append([start, self.length, kind])

    def add(self, text, kind=None):
        if not text:
            return
        start = self.length
        self.parts.append(text)
        self.length += len(text.encode('utf-16-le')) // 2
        if kind:
            self.style(start, kind)

    def inline(self, node):
        kind = node.type
        if kind == 'text':
            text = re.sub(r'(?i)<br\s*/?>', '\n', node.content)
            pos = 0
            for match in _LOCAL_LINK.finditer(text):
                self.add(text[pos:match.start()])
                self.add(match[1] or '文件', 'link')
                pos = match.end()
            self.add(text[pos:])
        elif kind in ('hardbreak', 'softbreak'):
            self.add('\n')
        elif kind == 'code_inline':
            self.add(node.content, 'code')
        else:
            start = self.length
            for child in node.children:
                self.inline(child)
            if kind == 'image' and start == self.length:
                self.add('图片')
            if kind in ('link', 'strong', 'em', 's', 'image'):
                self.style(start, 'link' if kind == 'image' else kind)

    def table(self, node):
        start = self.length
        for group in node.children:
            for row in group.children:
                if self.length > start:
                    self.add('\n')
                line = self.length
                for i, cell in enumerate(row.children):
                    if i:
                        self.add('\t')
                    prefix = self.length
                    self.inline(cell)
                    if self.length == prefix:
                        self.add('—')
                if group.type == 'thead':
                    self.style(line, 'strong')
        self.style(start, 'table')

    def listing(self, node, depth):
        ordered = node.type == 'ordered_list'
        start = int(node.attrs.get('start', 1))
        for i, item in enumerate(node.children, start):
            if i > start:
                self.add('\n')
            prefix = f'{i}.  ' if ordered else '•  '
            # Task boxes are parsed only at the beginning of a list item.
            first = item
            for kind in ('paragraph', 'inline', 'text'):
                if not first.children or first.children[0].type != kind:
                    break
                first = first.children[0]
            else:
                match = re.match(r'^\[([ xX])\]\s+', first.content)
                if match:
                    prefix = '☑  ' if match[1].strip() else '☐  '
                    first.token.content = first.content[match.end():]
            self.add('　' * min(3, depth) + prefix, 'marker')
            self.blocks(item.children, depth+1)

    def blocks(self, nodes, depth=0):
        start = self.length
        for node in nodes:
            if node.type == 'hr':
                continue
            if self.length > start:
                self.add('\n')
            pos = self.length
            if node.type in ('bullet_list', 'ordered_list'):
                self.listing(node, depth)
            elif node.type == 'blockquote':
                self.blocks(node.children, depth)
                self.style(pos, 'quote')
            elif node.type in ('fence', 'code_block'):
                self.add(node.content.rstrip('\n'), 'pre')
            elif node.type == 'table':
                self.table(node)
            else:
                self.inline(node)
                if node.type == 'heading':
                    self.style(pos, 'heading')

    def result(self):
        value = ''.join(self.parts).rstrip()
        clip = len(value) > MAX_VISIBLE
        if clip:
            value = value[:MAX_VISIBLE].rstrip()
        end = len(value.encode('utf-16-le')) // 2
        styles = [[a, min(b, end), k] for a, b, k in self.styles if a < end]
        return value + ('…' if clip else ''), styles


def render(raw):
    raw = source(raw)
    body = _Body()
    try:
        body.blocks(SyntaxTreeNode(_parser.parse(raw)).children)
        return body.result()
    except (ValueError, RecursionError, IndexError, KeyError, TypeError, RuntimeError):
        # A malformed answer must not stop the TV transport or approval channel.
        return raw[:MAX_VISIBLE], []


def plain(raw):
    value, _ = render(raw)
    return ' '.join(re.sub(r'(?m)^[　 ]*[•☑☐] +', '', value).split())


def for_tv(message):
    # Leave user speech, approval commands, questions, and choices byte-for-byte alone.
    if message.get('kind') not in ('answer', 'context', 'selected') or not message.get('value'):
        return message
    value, styles = render(message['value'])
    return dict(message, value=value, styles=styles)
