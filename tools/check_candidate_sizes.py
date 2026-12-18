import argparse
import io
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image


PACKAGE = 'com.jerbe.jianyin'
OUTPUT = Path(__file__).resolve().parents[1] / 'build' / 'acceptance' / 'candidate-sizes'


def ink(frame, area):
    mask = frame.crop(area).getchannel('R').point(lambda red: 255 if red < 90 else 0)
    bounds = mask.getbbox()
    if not bounds:
        raise AssertionError(f'Missing glyphs in {area}')
    left, top, right, bottom = bounds
    return right - left, bottom - top, min(top, mask.height - bottom)


def check_frame(frame, size, preview_top, keyboard_top):
    white = (255, 255, 255)
    rows = range(keyboard_top + 34, keyboard_top + 180)
    tile_top = next((row for row in rows if frame.getpixel((30, row)) == white), None)
    if tile_top is None:
        raise AssertionError('Expected the expanded candidate list')
    tile_end = next(row for row in range(tile_top, 1424) if frame.getpixel((30, row)) != white)
    tile_right = next(x for x in range(30, 720) if frame.getpixel((x, tile_top + 15)) != white)
    preview = ink(frame, (355 - size * 8, preview_top, 365 - size * 4, preview_top + 104))
    strip = ink(frame, (15, keyboard_top + 34, 38 + size * 4, tile_top - 4))
    expanded = ink(frame, (15, tile_top, tile_right - 2, tile_end))
    if preview[1] < size * 1.7 or min(strip[2], expanded[2]) < 2 or any(
            abs(actual - expected) > 1 for word in (strip, expanded)
            for actual, expected in zip(word[:2], preview[:2])):
        raise AssertionError(f'{size} dp (width, height, margin): {preview=} {strip=} {expanded=}')
    print(f'{size} dp: {preview[1]}/{strip[1]}/{expanded[1]} px, margins {strip[2]}/{expanded[2]} px')


def main():
    parser = argparse.ArgumentParser(description='Check candidate sizes on the Android 14 test emulator.')
    parser.add_argument('--serial', required=True)
    parser.add_argument('--package', default=PACKAGE, help='JianYin application ID for an isolated test build')
    parser.add_argument('--output', type=Path, default=OUTPUT)
    args = parser.parse_args()
    if not re.fullmatch(r'emulator-\d+', args.serial):
        parser.error('Use a test emulator serial')
    if not re.fullmatch(re.escape(PACKAGE) + r'(?:\.\w+)*', args.package):
        parser.error('Expected a JianYin application ID')

    def adb(*command):
        return subprocess.check_output(['adb', '-s', args.serial, *command], timeout=20)

    def screen():
        data = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        root = ET.fromstring(data[:data.index(b'</hierarchy>') + len(b'</hierarchy>')])
        if root.find('node').get('package') != args.package:
            raise AssertionError('The test app is no longer in the foreground')
        return root

    def scroll_to(label, start, end):
        for _ in range(4):
            adb('shell', 'input', 'swipe', '55', str(start), '55', str(end), '320')
            page = screen()
            if any('键盘操作' in node.get('text', '') for node in page.iter('node')):
                raise AssertionError('Unexpected keyboard guide in settings')
            if page.find(f'.//node[@text="{label}"]') is not None:
                return page
        raise AssertionError(f'Missing settings entry: {label}')

    def settings():
        data = adb('exec-out', 'run-as', args.package, 'cat', 'shared_prefs/jianyin_preferences.xml')
        return {item.get('name'): item.get('value', item.text) for item in ET.fromstring(data)}

    def tap(horizontal, vertical):
        adb('shell', 'input', 'tap', str(horizontal), str(vertical))

    initial = settings()
    required = dict(keyboard_layout='wubi86', chinese_mode='true')
    height = int(initial.get('keyboard_height_dp', 0))
    page = screen()
    trial = page.find('.//node[@class="android.widget.EditText"]')
    ime = args.package + '/' + ('' if args.package == PACKAGE else PACKAGE) + '.ime.JianYinImeService'
    if (height not in (200, 230) or not required.items() <= initial.items()
            or initial.get('privacy_mode') != 'true'
            or initial.get('keyboard_theme', 'blue') != 'blue'
            or page.find('node').get('bounds') != '[0,0][720,1520]'
            or trial is None or trial.get('package') != args.package or not trial.get('text').startswith('试试输入 WQVB')
            or page.find('.//node[@text="试打"]') is None
            or adb('shell', 'settings', 'get', 'secure', 'default_input_method').strip() != ime.encode()):
        parser.error('Expected the 720x1520 Wubi test setup described in README.md')
    output = args.output / f'{height}dp'
    output.mkdir(parents=True, exist_ok=True)
    keyboard_top = 1424 - height * 2
    first_row = keyboard_top + 146
    left, top, right, bottom = map(int, re.findall(r'\d+', trial.get('bounds')))
    tap((left + right) // 2, (top + bottom) // 2)
    time.sleep(1.5)
    screen()
    adb('shell', f'input tap 112 {first_row}; input tap 41 {first_row}; input tap 358 1305; input tap 429 1305')
    field = screen().find('.//node[@class="android.widget.EditText"]')
    if field is None or field.get('text') != trial.get('text'):
        raise AssertionError('Unconfirmed Wubi code changed the trial field')
    tap(670, keyboard_top + 62)
    adb('shell', 'input', 'swipe', '48', '840', '48', '360', '530')
    page = screen()
    slider = page.find('.//node[@content-desc="候选字号"]')
    preview = page.find('.//node[@text="你好　中国　输入"]')
    if slider is None or preview is None:
        raise AssertionError('The candidate size slider and preview must be visible')
    slider_top = int(re.findall(r'\d+', slider.get('bounds'))[1])
    preview_top = int(re.findall(r'\d+', preview.get('bounds'))[1])

    def set_size(size):
        tap(96 + (size - 14) * 33, slider_top + 18)
        time.sleep(0.5)
        if int(settings().get('candidate_text_size', 21)) != size:
            raise AssertionError(f'Could not select {size} dp')

    try:
        for size in range(14, 31):
            set_size(size)
            frame = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p'))).convert('RGB')
            frame.save(output / f'{size}.png')
            check_frame(frame, size, preview_top, keyboard_top)
    finally:
        set_size(int(initial.get('candidate_text_size', 21)))
    tap(653, 1365)
    adb('shell', 'input', 'keyevent', 'BACK')
    time.sleep(0.6)
    bottom = scroll_to('检查更新', 1280, 210)
    if bottom.find('.//node[@text="清空本机记录并开启隐私模式"]') is None:
        raise AssertionError('Unexpected settings footer')
    scroll_to('试打', 210, 1280)


if __name__ == '__main__':
    main()
