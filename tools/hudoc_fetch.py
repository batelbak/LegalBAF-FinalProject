"""Download judgments from HUDOC as plain text, one line per paragraph or heading."""
import html.parser
import re
import time
import urllib.request

URL = "https://hudoc.echr.coe.int/app/conversion/docx/html/body?library=ECHR&id="
BLOCKS = {"p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "div", "br", "tr", "td"}


class NoEnglishText(Exception):
    """HUDOC lists the judgment but holds no English text (usually French only)."""


class _Text(html.parser.HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.out, self.skip = [], 0

    def handle_starttag(self, tag, attrs):
        if tag in ("script", "style"):
            self.skip += 1
        elif tag in BLOCKS:
            self.out.append("\n")

    def handle_endtag(self, tag):
        if tag in ("script", "style"):
            self.skip -= 1
        elif tag in BLOCKS:
            self.out.append("\n")

    def handle_data(self, data):
        if not self.skip:
            self.out.append(re.sub(r"\s+", " ", data))


def to_text(page):
    parser = _Text()
    parser.feed(page)
    lines = (re.sub(r"[ \u00a0]+", " ", line).strip() for line in "".join(parser.out).split("\n"))
    return "\n".join(line for line in lines if line)


def fetch(case_id, tries=3):
    request = urllib.request.Request(URL + case_id, headers={"User-Agent": "Mozilla/5.0 (compatible; research script)"})
    for attempt in range(tries):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                page = response.read().decode("utf-8", "replace")
            if len(page) < 2000:
                raise NoEnglishText(case_id)
            return to_text(page)
        except OSError:
            if attempt == tries - 1:
                raise
            time.sleep(3 * (attempt + 1))
