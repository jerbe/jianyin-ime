import argparse
import re
from collections import defaultdict

from build_lexicon import ASSETS, fetch


REPO = 'rime/rime-wubi'
REVISION = '152a0d3f3efe40cae216d1e3b338242446848d07'
SOURCES = {
    'wubi86.dict.yaml': 'f833d86b72341fe82e069a425b6625f29ef85f1bc0f34f6fb7975fe514888b5a',
    'AUTHORS': '4e4ca0e3ae6763a7cd5913f92c3b28091a7ec97d5cf4fc96c8f1a294e43f2839',
    'LICENSE': 'da7eabb7bafdf7d3ae5e9f223aa5bdc1eece45ac569dc21b3b037520b4464768',
}


def generate(source):
    entries = []
    for line in source.split('\n...\n', 1)[1].splitlines():
        if not line or line.startswith('#'):
            continue
        word, code, *details = line.split('\t')
        if re.fullmatch('[a-y]{1,4}', code):
            entries.append((code, word, int(details[0]) if details else 0))
    entries.extend([('tubq', '简隐', 0), ('tbli', '简隐输入法', 0)])
    entries.sort(key=lambda entry: -entry[2])
    rows = defaultdict(dict)
    for code, word, weight in entries:
        rows[code][word] = None
    for code, word, weight in entries:
        for length in range(1, len(code)):
            candidates = rows[code[:length]]
            if len(candidates) < 12:
                candidates[word] = None
    print(f'{len(entries)} Wubi entries, {len(rows)} codes including prefixes')
    return ''.join(code + '\t' + '\t'.join(rows[code]) + '\n' for code in sorted(rows))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--offline', action='store_true')
    args = parser.parse_args()
    files = {name: fetch(REPO, REVISION, name, digest, args.offline).read_text(encoding='utf-8')
             for name, digest in SOURCES.items()}
    table = generate(files['wubi86.dict.yaml'])
    notice = (f'Wubi 86 dictionary from https://github.com/{REPO}/blob/{REVISION}/wubi86.dict.yaml\n'
              'Adapted by tools/build_wubi.py with entries for 简隐 and 简隐输入法. Codes A–Y are grouped by weight with prefix completions.\n'
              'The dictionary is distributed under LGPL v3. See also GPL-3.0.txt.\n\n'
              + files['AUTHORS'] + '\n' + files['wubi86.dict.yaml'].split('---', 1)[0]
              + '\n' + files['LICENSE'])
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / 'wubi86.tsv').write_bytes(table.encode('utf-8'))
    (ASSETS / 'WUBI-NOTICE.txt').write_bytes(notice.encode('utf-8'))


if __name__ == '__main__':
    main()
