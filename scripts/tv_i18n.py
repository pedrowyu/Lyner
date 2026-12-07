r"""Wraps visible English string literals in the TV module with L(...).

Lexes each Kotlin file (comments, raw strings, char literals, ${...} nesting),
picks literals that read as UI text, and rewrites them:
  "Play Next"              -> L("Play Next")
  "Added to “${x.trim()}”" -> L("Added to “%1\$s”", x.trim())
Writes the keys to keys.json. Run with --apply to rewrite files.
"""
import re, sys, json, glob

SKIP_FILES = {"TvAuthServer.kt", "TvSettings.kt", "TvSignIn.kt", "TvRefreshRateController.kt",
              "TvUsbMusic.kt", "TvStrings.kt"}
SKIP_LINE = re.compile(r"Log\.|TAG|getField|Regex\(|Mozilla|@Suppress|@SuppressLint|prefs\.|getString\(|putString\(|KEY_|startsWith\(|== \"|!= \"|DEFAULT_NICKNAME|contentType|key = ")

def lex_string(src, i):
    """src[i] == '"' (not raw). Returns (end_index_after_quote, parts) where parts
    is a list of ('lit', text) / ('expr', text)."""
    assert src[i] == '"'
    j = i + 1; parts = []; buf = ''
    while True:
        c = src[j]
        if c == '\\':
            buf += src[j:j+2]; j += 2; continue
        if c == '"':
            if buf: parts.append(('lit', buf))
            return j + 1, parts
        if c == '\n':
            raise ValueError('newline in string')
        if c == '$' and src[j+1] == '{':
            if buf: parts.append(('lit', buf)); buf = ''
            k = j + 2; depth = 1
            while depth:
                ch = src[k]
                if ch == '"':
                    if src[k:k+3] == '"""':
                        e = src.index('"""', k + 3); k = e + 3; continue
                    k, _ = lex_string(src, k); continue
                if ch == '{': depth += 1
                elif ch == '}': depth -= 1
                k += 1
            parts.append(('expr', src[j+2:k-1])); j = k; continue
        if c == '$' and re.match(r'[A-Za-z_]', src[j+1]):
            if buf: parts.append(('lit', buf)); buf = ''
            m = re.match(r'[A-Za-z_][A-Za-z0-9_]*', src[j+1:])
            parts.append(('expr', m.group(0))); j += 1 + len(m.end() and m.group(0)); continue
        buf += c; j += 1

def visible(parts):
    lit = ''.join(t for k, t in parts if k == 'lit')
    if not re.search(r'[A-Za-z]{2}', lit): return False
    if not (re.match(r'\s*[A-Z“]', lit) or ' ' in lit.strip()): return False
    if ' ' not in lit and re.fullmatch(r'[a-z][A-Za-z0-9_]*', lit): return False
    if re.fullmatch(r'[a-z0-9_.:/\-]+', lit): return False
    if re.fullmatch(r'[A-Z0-9_]+', lit) and '_' in lit: return False
    if lit.startswith(('http', '/', '#', 'content:', 'android.')): return False
    return True

def process(path, keys, apply):
    src = open(path, encoding='utf-8').read()
    out = []; i = 0; n = len(src); changed = 0
    while i < n:
        c = src[i]
        if src.startswith('//', i):
            e = src.find('\n', i); e = n if e < 0 else e; out.append(src[i:e]); i = e; continue
        if src.startswith('/*', i):
            e = src.index('*/', i) + 2; out.append(src[i:e]); i = e; continue
        if src.startswith('"""', i):
            e = src.index('"""', i + 3) + 3
            while e < n and src[e] == '"': e += 1
            out.append(src[i:e]); i = e; continue
        if c == "'":
            m = re.match(r"'(\\.|[^'\\])'", src[i:])
            if m: out.append(m.group(0)); i += m.end(); continue
        if c == '"':
            end, parts = lex_string(src, i)
            line_start = src.rfind('\n', 0, i) + 1; line_end = src.find('\n', i)
            line = src[line_start:line_end]
            prev = src[max(0, i - 2):i]
            ok = visible(parts) and not SKIP_LINE.search(line) and 'const val' not in line \
                and not line.lstrip().startswith('@') and prev[-1:] != '(' or (visible(parts) and prev[-1:] == '(' and not SKIP_LINE.search(line) and 'const val' not in line)
            if ok and visible(parts):
                fmt = ''; args = []
                for k, t in parts:
                    if k == 'lit': fmt += t.replace('%', '%%')
                    else:
                        args.append(t); fmt += '%' + str(len(args)) + '\\$s'
                keys.setdefault(fmt, path.split('/')[-1])
                rep = 'L("' + fmt + '"' + ''.join(', ' + a for a in args) + ')'
                out.append(rep); changed += 1
            else:
                out.append(src[i:end])
            i = end; continue
        out.append(c); i += 1
    if apply and changed:
        res = ''.join(out)
        if 'import com.music.bitchord.ui.tv.i18n.L' not in res:
            res = re.sub(r'(\npackage [^\n]+\n)', r'\1\nimport com.music.bitchord.ui.tv.i18n.L\n', res, count=1)
        open(path, 'w', encoding='utf-8').write(res)
    return changed

keys = {}
apply = '--apply' in sys.argv
total = 0
for p in sorted(glob.glob('tv/src/main/java/**/*.kt', recursive=True)):
    if p.split('/')[-1] in SKIP_FILES: continue
    total += process(p, keys, apply)
json.dump(keys, open('/tmp/tv_keys.json', 'w'), ensure_ascii=False, indent=0)
print(total, len(keys))
