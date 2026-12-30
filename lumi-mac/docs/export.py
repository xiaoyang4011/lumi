"""Build a self-contained offline copy of the three Lumi guides. No device access."""
import argparse
import base64
from html import escape
from pathlib import Path
import re

from markdown_it import MarkdownIt

HERE = Path(__file__).resolve().parent
PAGES = {'setup': '用户指南', 'agent': 'Agent 安装', 'architecture': '技术架构'}
TITLES = {'setup': '在电视上用 Lumi', 'agent': '安装与验收', 'architecture': '通信与 Codex 接入'}
CHART = """
<figure aria-label="从电视到 Codex 的数据流">
<div class="flow">
<div><strong>Lumi TV</strong><small>按键 · 收音 · 显示</small></div>
<span>加密直连<b>⇄</b></span>
<div><strong>Mac 服务</strong><small>本地转写 · 桌面编码</small></div>
<span>文字<b>⇄</b></span>
<div><strong>Codex</strong><small>临时问答 · 已有会话</small></div>
</div>
<figcaption>语音在 Mac 上转成文字。桌面画面从 Mac 直接传回电视，不经过 Codex。</figcaption>
</figure>"""


def document(page):
    md = MarkdownIt('commonmark', {'html': True}).enable('table')
    body = md.render((HERE / (page.upper()+'.md')).read_text(encoding='utf-8'))
    body = re.sub(r'^<h1>.*?</h1>', '', body)
    body = re.sub(r'<pre><code class="language-mermaid">.*?</code></pre>', CHART, body, flags=re.S)
    body = re.sub(r'<a id="(\w+)"></a>\s*', rf'<span id="{page}-\1"></span>', body)

    def link(match):
        file, anchor = match.groups()
        name = file.lower() if file else page
        if name not in PAGES:
            raise ValueError(f'Unknown document {name}')
        return 'href="#' + name + ('-' + anchor if anchor else '') + '"'

    body = re.sub(r'href="(?:(\w+)\.md)?(?:#(\w+))?"', link, body)
    toc = []

    def heading(match):
        number, _, label = match[1].rpartition('　')
        target = f'{page}-s{len(toc)}'
        num = number.zfill(2) if number else '·'
        toc.append(f'<a href="#{target}"><b>{num}</b>{label}</a>')
        return f'<h2 id="{target}"><i>{num}</i>{label}</h2>'

    def table(match):
        labels = re.findall(r'<th>(.*?)</th>', match[0])
        cols = iter(labels * match[0].count('<tr>'))
        return re.sub('<td>', lambda _: '<td data-col="'+escape(next(cols))+'">', match[0])

    body = re.sub(r'<h2>(.*?)</h2>', heading, body)
    body = re.sub(r'<table>.*?</table>', table, body, flags=re.S)
    body = body.replace('<blockquote>', '<div class="callout"><div class="cap">发给安装 Agent'
                        '<button type="button" id="copy">复制这段话</button></div><blockquote>')
    body = body.replace('</blockquote>', '</blockquote></div>')
    return f"""<section id="{page}">
    <aside><p>本页目录</p>{''.join(toc)}</aside>
    <article><div class="eyebrow">Lumi TV 1.0.0 <span>·</span> Mac 1.0.0</div>
    <h1>{TITLES[page]}</h1>{body}<footer><a href="#{page}">回到页首 ↑</a></footer></article>
    </section>"""


def render():
    icon = base64.b64encode((HERE.parent/'assets/icon.svg').read_bytes()).decode()
    nav = ''.join(f'<a href="#{key}">{label}</a>' for key, label in PAGES.items())
    template = (HERE / 'guide.template.html').read_text(encoding='utf-8')
    return (template.replace('@@ICON@@', icon).replace('@@NAV@@', nav)
            .replace('@@GUIDES@@', '\n'.join(map(document, PAGES))))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', nargs='?', type=Path, default=HERE.parent/'build/Lumi-Guide.html')
    file = parser.parse_args().output
    file.parent.mkdir(parents=True, exist_ok=True)
    file.write_text(render(), encoding='utf-8')
