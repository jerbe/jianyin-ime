"""Regenerate the bundled dictionary with Python 3.9+ (standard library only).

    python tools/build_lexicon.py             # fetch missing pinned sources
    python tools/build_lexicon.py --offline   # require cache in build/ime-data

The Android build consumes the generated assets directly and never runs this tool.
"""

import argparse
import hashlib
import re
import unicodedata
from functools import lru_cache
from pathlib import Path
from urllib.request import urlopen


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'
CACHE = ROOT / 'build/ime-data'
CHAR_COUNT = 6500
WORD_COUNT = 45000
SOURCES = (
    ('fxsjy/jieba', '67fa2e36e72f69d9134b8a1037b83fbb070b9775', 'jieba/dict.txt',
     '7197c3211ddd98962b036cdf40324d1ea2bfaa12bd028e68faa70111a88e12a8',
     '18ba0984839f85853b29fadaf992f7dba8fd0ca0fbeae34de2b8735222dc7a37'),
    ('mozillazg/pinyin-data', '5294a278fbb187bd8fe966b7e83151e0416f22b3', 'pinyin.txt',
     '5242bb4fb1efe352a9eeda8276c00cb6a503560f2c4a579382e9e2691e9846dc',
     '9c048697be2502a16e8bcb282d5d465a07295b2def0ffb05a269c5d39dbe1586'),
    ('mozillazg/phrase-pinyin-data', '99b9fa87503f6598c94dd7c083c170b71675410b', 'large_pinyin.txt',
     '6d88cd05ad11fcd4f855eea2a5a9c639a3c2edc3ea754d2ab402ba128dbe3d2b',
     '89ac55df747e4776088c3e77531ef61b973a1a59dd8e6a4548a58996da9a4f70'),
)

# Reserve a few everyday terms that are underrepresented in the source corpus.
EVERYDAY = set('''
输入法 拼音输入法 全拼 简拼 词库 候选词 键盘 按键 九宫格 表情 剪贴板 剪切板
拼音 中文 英文 字母 标点 短语 手机 安卓 下载 软件 设置 登录 注册 你好 谢谢
早安 早上好 晚安 晚上好 再见 没关系 不客气 对不起 好的 没问题 辛苦了 加油
我爱你 大家好 你们好 朋友 生日快乐 一路平安 再联系 今天 明天 上班 下班
'''.split())

# Restrict secondary readings to everyday usages. Historical readings of common
# characters in the full source dictionary would otherwise swamp rare syllables.
ALTERNATES = '''
了liao 地de 的di 得dei 着zhao,zhuo 还huan 行hang 长chang 重chong 乐yue 和hu,huo 谁shei
朝zhao 都du 没mo 会kuai 给ji 传zhuan 便pian 觉jiao 差chai,ci 参shen,cen 调tiao 校jiao
藏zang 弹tan 似si 曾zeng 系ji 率shuai 角jue 解xie 薄bo 咱za 露lou 降xiang 血xie 扎za
单shan,chan 厦xia 省xing 佛fo 圈juan 数shuo 折she 模mu 屏bing 绿lu 粘nian 剥bao 称chen
壳qiao 柏bo 咽ye 恶wu 叶xie 车ju 乘sheng 读dou 秘bi 塞se 扒pa 亲qing 这zhei 那nei 哪nei
什shi 卡qia 盛cheng 钥yue 熟shou 朴piao,po 落la,lao 刨bao 抹ma 吓he 石dan 强jiang 泊bo
阿e 大dai 劲jing 栖xi 夹ga 拓ta 扁pian 查zha 汤shang 娜nuo 尉yu 颤zhan 颈geng 陆liu
扛gang 咳hai 拗niu 氏zhi 爪zhua 迫pai 茄qie 弄long 畜xu 澄deng 乾gan 削xiao
'''


def fetch(repo, revision, name, digest, offline):
    path = CACHE / (repo.split('/')[-1] + '_' + Path(name).name)
    if path.exists():
        data = path.read_bytes()
    elif offline:
        raise FileNotFoundError(path)
    else:
        with urlopen(f'https://raw.githubusercontent.com/{repo}/{revision}/{name}', timeout=45) as result:
            data = result.read()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'SHA-256 mismatch for {path}')
    if not path.exists():
        CACHE.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    return path


@lru_cache(maxsize=None)
def syllable(source):
    decomposed = unicodedata.normalize('NFD', source.lower()).replace('u\u0308', 'v')
    text = ''.join(ch for ch in decomposed if not unicodedata.combining(ch))
    if text.startswith(('jv', 'qv', 'xv', 'yv')):
        text = text[0] + 'u' + text[2:]
    if not re.fullmatch('[a-z]+', text):
        raise ValueError(f'Invalid syllable {source!r}')
    return text


def load_characters(path):
    readings = {}
    for line in path.read_text(encoding='utf-8').splitlines():
        if not line.startswith('U+'):
            continue
        code, raw = line.partition('#')[0].split(':')
        char = chr(int(code[2:], 16))
        # Use the common simplified Chinese repertoire to filter rare variants.
        if '\u4e00' <= char <= '\u9fff' and char.encode('gb2312', 'ignore'):
            readings[char] = tuple(dict.fromkeys(map(syllable, raw.strip().split(','))))
    return readings


def choose_words(path, readings):
    chars, words = [], []
    with path.open(encoding='utf-8') as source:
        for line in source:
            word, frequency, _ = line.split()
            if 1 <= len(word) <= 6 and all(c in readings for c in word):
                (chars if len(word) == 1 else words).append((word, int(frequency)))
    chars.sort(key=lambda pair: (-pair[1], pair[0]))
    words.sort(key=lambda pair: (pair[0] not in EVERYDAY, -pair[1], pair[0]))
    return dict(chars[:CHAR_COUNT]), dict(words[:WORD_COUNT])


def load_phrases(path, words):
    phrases = {}
    with path.open(encoding='utf-8') as source:
        for line in source:
            word, _, raw = line.partition(':')
            if word not in words or word in phrases:
                continue
            syllables = raw.partition('#')[0].split()
            if len(syllables) == len(word):
                phrases[word] = "'".join(map(syllable, syllables))
    return phrases


def spell_compound(word, phrases, readings):
    # Keep known readings inside longer names, e.g. 长江 + 大桥.
    parts = []
    while word:
        for end in range(len(word), 1, -1):
            if word[:end] in phrases:
                parts.append(phrases[word[:end]])
                word = word[end:]
                break
        else:
            parts.append(readings[word[0]][0])
            word = word[1:]
    return "'".join(parts)


def generate(paths):
    lexicon, single, compound = paths
    readings = load_characters(single)
    chars, words = choose_words(lexicon, readings)
    if len(chars) != CHAR_COUNT or len(words) != WORD_COUNT:
        raise ValueError('Insufficient source entries')
    phrases = load_phrases(compound, words)
    rows = {}
    for word, frequency in {**chars, **words}.items():
        spelling = phrases.get(word) or spell_compound(word, phrases, readings)
        rows[spelling, word] = frequency
    for entry in ALTERNATES.split():
        char = entry[0]
        if char not in chars:
            continue
        for spelling in entry[1:].split(','):
            if spelling not in readings[char][1:]:
                raise ValueError(f'Invalid alternate reading: {char} {spelling}')
            rows[spelling, char] = max(1, chars[char] // 20)
    ordered = sorted(rows.items(), key=lambda pair: (-pair[1], pair[0]))
    print(f'{len(chars)} characters, {len(words)} words ({len(phrases)} phrase readings), '
          f'{len(rows) - len(chars) - len(words)} alternate readings')
    return ''.join(f'{key}\t{word}\t{freq}\n' for (key, word), freq in ordered)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--offline', action='store_true', help='Read only from build/ime-data')
    args = parser.parse_args()
    paths = []
    notices = ['简隐输入法离线拼音词库 / JianYin IME offline pinyin dictionary\n\n'
               'Generated by tools/build_lexicon.py. Frequencies and spellings were selected, '
               'merged and normalized. Alternate single-character readings have reduced weights.']
    for repo, revision, name, data_hash, license_hash in SOURCES:
        paths.append(fetch(repo, revision, name, data_hash, args.offline))
        license_path = fetch(repo, revision, 'LICENSE', license_hash, args.offline)
        license_text = license_path.read_text(encoding='utf-8').strip()
        notices.append(f'{repo}\nhttps://github.com/{repo}/blob/{revision}/{name}\n\n{license_text}')
    lexicon = generate(paths)
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / 'pinyin.tsv').write_bytes(lexicon.encode('utf-8'))
    (ASSETS / 'NOTICE.txt').write_bytes(('\n\n'.join(notices) + '\n').encode('utf-8'))


if __name__ == '__main__':
    main()
