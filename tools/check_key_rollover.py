import argparse
import itertools
import re
import subprocess
import time
import xml.etree.ElementTree as ET


PACKAGE = 'com.jerbe.jianyin'
ROWS = [('qwertyuiop', 41, 1160), ('asdfghjkl', 75, 1232), ('zxcvbnm', 146, 1306)]
KEYS = {letter: (start + 71 * i, y) for row, start, y in ROWS for i, letter in enumerate(row)}
KEYS['enter'] = (650, 1377)
KEYS['space'] = (340, 1375)
KEYS['gap'] = (395, 1232)
KEYS['english_s'] = (146, 1260)
KEYS['english_comma'] = (210, 1385)


def main():
    parser = argparse.ArgumentParser(description='Test overlapping keys, cursor dragging and long press in the empty JianYin trial field.')
    parser.add_argument('--serial', required=True)
    args = parser.parse_args()
    if not re.fullmatch(r'emulator-\d+', args.serial):
        parser.error('Use an Android test emulator')

    def adb(*cmd):
        return subprocess.check_output(['adb', '-s', args.serial, *cmd], timeout=20).decode('utf-8').strip()

    def trial():
        xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        root = ET.fromstring(xml[:xml.index('</hierarchy>') + len('</hierarchy>')])
        field = root.find(f'.//node[@package="{PACKAGE}"][@class="android.widget.EditText"][@focused="true"]')
        if field is None or root.find('.//node[@text="试打"]') is None:
            parser.error('Focus the trial field on the JianYin settings screen')
        value = field.get('text')
        return '' if value == '点这里试试输入「你好」' else value

    if (adb('shell', 'wm size') != 'Physical size: 720x1520'
            or adb('shell', 'wm density') != 'Physical density: 320'
            or adb('shell', 'settings get secure default_input_method') != PACKAGE + '/.ime.JianYinImeService'):
        parser.error('Expected the 720x1520, 320 dpi test emulator with JianYin selected')
    def preferences():
        prefs = adb('exec-out', 'run-as', PACKAGE, 'cat', 'shared_prefs/jianyin_preferences.xml')
        return {item.get('name'): item.get('value', item.text) for item in ET.fromstring(prefs)}

    settings = preferences()
    if (settings.get('keyboard_layout') != '26' or settings.get('keyboard_height_dp') != '200'
            or settings.get('candidate_text_size', '21') != '21' or settings.get('privacy_mode') != 'true'
            or settings.get('chinese_mode', 'true') != 'true' or 'mInputShown=true' not in adb('shell', 'dumpsys input_method')
            or trial()):
        parser.error('Open the empty trial field in Chinese 26-key mode, 200 dp, 21 dp candidates and privacy on')

    def touch(slot, key=None, *, move=None):
        events = [f'3:47:{slot}']
        if key is None and move is None:
            events.append('3:57:-1')
        else:
            if move is None:
                events.append(f'3:57:{slot + 1}')
            x, y = KEYS[key] if move is None else move
            events.extend((f'3:53:{round(x * 32767 / 720)}', f'3:54:{round(y * 32767 / 1520)}', '3:58:640'))
        if adb('emu', 'event', 'send', *events, '0:0:0') != 'OK':
            raise RuntimeError('Emulator did not accept the touch event')
        time.sleep(.015)

    cases = [(word, order) for word in ('af', 'gg', 'nia', 'aba', 'aaa')
             for order in itertools.permutations(range(len(word)))]
    expected = ''.join(word for word, _ in cases)
    for word, order in cases:
        try:
            for slot, letter in enumerate(word):
                touch(slot, letter)
        finally:
            for slot in order:
                touch(slot)
    if trial():
        raise AssertionError('Unconfirmed letters reached the editor')
    touch(0, 'enter')
    touch(0)
    actual = trial()
    if actual != expected:
        raise AssertionError(f'Expected {len(expected)} letters in press order, first mismatch at '
                             f'{next(i for i, pair in enumerate(itertools.zip_longest(expected, actual)) if pair[0] != pair[1])}')
    adb('shell', 'input keyevent ' + ' '.join(['KEYCODE_DEL'] * len(expected)))
    print(f'{len(cases)} release orders passed, {len(expected)} letters in press order')

    timeout = adb('shell', 'settings get secure long_press_timeout')
    hold = (int(timeout) if timeout.isdigit() else 500) / 1000 + .23

    def cursor(expected):
        time.sleep(.2)
        state = adb('shell', 'dumpsys input_method')
        match = re.search(r'mCursorSelStart=(-?\d+) mCursorSelEnd=(-?\d+)', state)
        if not match or match.groups() != (str(expected), str(expected)):
            raise AssertionError(f'Expected caret at {expected}, got {match.groups() if match else "no selection"}')

    def drag(key, *moves):
        try:
            touch(0, key)
            for x, y, expected in moves:
                touch(0, move=(x, y))
                cursor(expected)
        finally:
            touch(0)
        cursor(moves[-1][-1])

    line = '1234567890'
    seed = line + '\n' + line
    adb('shell', f'input text {line}; input keyevent 66; input text {line}')
    cursor(21)
    drag('g', (230, 1232, 17), (306, 1160, 19))
    drag('g', (359, 1160, 8), (359, 1240, 19))
    drag('t', (330, 1399, 21))
    drag('gap', (323, 1232, 19))
    adb('shell', 'input tap 289 1232; input tap 75 1232')
    drag('space', (209, 1375, 15))
    if trial() != seed:
        raise AssertionError('Moving the cursor changed the text or confirmed the draft')
    adb('shell', 'input tap 340 1375')
    if trial() != seed[:15] + '法' + seed[15:]:
        raise AssertionError('The pending candidate was not inserted at the new caret position')
    adb('shell', 'input keyevent KEYCODE_MOVE_END ' + ' '.join(['KEYCODE_DEL'] * (len(seed) + 1)))
    if trial():
        raise AssertionError('Expected an empty field after the cursor tests')
    print('Cursor direction, reversal, edge stop, key gap, space and pending draft passed')

    def slide(key, *points, check_empty=False):
        try:
            touch(0, key)
            time.sleep(hold)
            for point in points:
                touch(0, move=point)
            if check_empty and trial():
                raise AssertionError('Long press inserted a character before release')
        finally:
            touch(0)

    slide('g', (359, 1000))
    if trial():
        raise AssertionError('Sliding above the popup must cancel')
    slide('g', check_empty=True)
    slide('g', (48, 1232))
    slide('g', (680, 1232))
    slide('g', (680, 1232), (359, 1232))
    slide('g', (48, 1140))
    slide('g', (680, 1140))
    slide('q')
    slide('p')
    slide('q', (10, 1160))
    slide('p', (710, 1160))
    expected = '%gG%gG10qP'
    if trial() != expected:
        raise AssertionError('Expected default symbol, horizontal overshoot, recentering and edge selections')
    adb('shell', 'input keyevent ' + ' '.join(['KEYCODE_DEL'] * len(expected)))
    print('Default symbol, left/right overshoot, recentering, vertical cancellation and edge keys passed')

    adb('shell', 'input tap 289 1232; input tap 75 1232')
    slide('q')
    adb('shell', 'input tap 658 1305')
    slide('p')
    if trial():
        raise AssertionError('Sliding while composing Chinese submitted the draft')
    adb('shell', 'input tap 340 1375')
    if trial() != '法0':
        raise AssertionError('Expected the candidate and only the last selected suffix')
    adb('shell', 'input keyevent 67 67')
    print('Chinese spelling, suffix undo and combined confirmation passed')

    if settings.get('english_keyboard_layout', '26') == '26':
        def letter_mode(enabled):
            def active():
                return preferences().get('english_letter_mode', 'false') == 'true'
            if active() != enabled:
                slide('english_comma')
                time.sleep(.45)
                if active() != enabled:
                    raise AssertionError('Holding comma did not switch English modes')

        adb('shell', 'input tap 559 1374; sleep .6')
        try:
            letter_mode(False)
            slide('english_s', check_empty=True)
            if trial() != '!':
                raise AssertionError('An explicit selection on an idle English keyboard should commit once')
            adb('shell', 'input keyevent 67; input tap 75 1260; input tap 430 1320; input tap 288 1320')
            slide('english_s')
            if trial():
                raise AssertionError('An English draft reached the editor before confirmation')
            adb('shell', 'input tap 341 1384')
            if trial() != 'abc!':
                raise AssertionError('Expected abc! after one confirmation')
            adb('shell', 'input keyevent 67 67 67 67; input tap 75 1260')
            letter_mode(True)
            if trial():
                raise AssertionError('Holding comma committed the draft or inserted a comma')
            adb('shell', 'input tap 75 1260')
            if trial() != 'a':
                raise AssertionError('Letter mode must commit the first key immediately')
            adb('shell', 'input tap 430 1320; input tap 288 1320; input tap 210 1385')
            slide('english_s', (83, 1260))
            slide('english_s', (83, 1260), (146, 1260))
            slide('english_s', (216, 1260))
            if trial() != 'abc,s!S':
                raise AssertionError('Letter mode, short comma or horizontal selection failed')
            adb('shell', 'input keyevent 67 67 67 67 67 67 67')
            letter_mode(False)
            adb('shell', 'input tap 75 1260')
            if trial():
                raise AssertionError('Returning to word mode must restore candidate confirmation')
            adb('shell', 'input tap 658 1320')
            print('English comma toggle, immediate letters, word confirmation and horizontal selection passed')
        finally:
            letter_mode(settings.get('english_letter_mode') == 'true')
            adb('shell', 'input tap 559 1384')


if __name__ == '__main__':
    main()
