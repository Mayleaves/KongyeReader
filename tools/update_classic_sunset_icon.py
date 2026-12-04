"""Use light classic artwork as the size reference for every launcher icon."""
from pathlib import Path
import xml.etree.ElementTree as ET

ANDROID = 'http://schemas.android.com/apk/res/android'
AAPT = 'http://schemas.android.com/aapt'


def update():
    drawable = Path(__file__).resolve().parents[1] / 'app/src/main/res/drawable'
    ET.register_namespace('android', ANDROID)
    ET.register_namespace('aapt', AAPT)
    root = ET.parse(drawable / 'ic_launcher_foreground.xml').getroot()
    group = root.find('group')
    sun = ET.Element('path', {f'{{{ANDROID}}}pathData': 'M132,128m-54,0a54,54 0,1 1,108 0a54,54 0,1 1,-108 0'})
    attr = ET.SubElement(sun, f'{{{AAPT}}}attr', {'name': 'android:fillColor'})
    gradient = ET.SubElement(attr, 'gradient', {f'{{{ANDROID}}}{k}': v for k, v in
        dict(startX='78', startY='74', endX='78', endY='182', type='linear').items()})
    for offset, color in [('0', '#FFFF7E67'), ('1', '#3FFFB88C')]:
        ET.SubElement(gradient, 'item', {f'{{{ANDROID}}}offset': offset, f'{{{ANDROID}}}color': color})
    group.insert(0, sun)
    ET.indent(root)
    ET.ElementTree(root).write(drawable / 'ic_launcher_fg_sunset.xml', encoding='utf-8', xml_declaration=True)
    # Reward artwork originally used 2.22x heads; light classic uses 2.06x.
    for style in ('gold', 'neon'):
        file = drawable / f'ic_launcher_fg_{style}.xml'
        reward = ET.parse(file).getroot()
        outer = reward.find('group')
        if any(e.get(f'{{{ANDROID}}}name') == 'classic_head_size' for e in outer):
            continue
        children = list(outer)
        first = next(i for i, e in enumerate(children) if e.get(f'{{{ANDROID}}}pathData', '').startswith('M133.9,252.66'))
        last = next(i for i, e in enumerate(children) if e.get(f'{{{ANDROID}}}pathData', '').startswith('M88,334'))
        ratio = 2.06 / 2.22
        head = ET.Element('group', {f'{{{ANDROID}}}{k}': v for k, v in dict(
            name='classic_head_size', scaleX=f'{ratio:.9f}', scaleY=f'{ratio:.9f}',
            translateX=f'{255.2 - 256 * ratio:.9f}', translateY=f'{271.26 - 246 * ratio:.9f}').items()})
        for child in children[first:last]:
            outer.remove(child)
            head.append(child)
        outer.insert(first, head)
        ET.indent(reward)
        ET.ElementTree(reward).write(file, encoding='utf-8', xml_declaration=True)
    # Fit each alternate silhouette to the light classic head width (46 * 2.06).
    for style, first_path, last_path, half_width, center_y in (
        ('minlight', 'M256,135.88', 'M88,334', 101.76, 244),
        ('minimal', 'M256,135.88', 'M88,334', 101.76, 244),
        ('mingold', 'M256,135.88', 'M88,334', 101.76, 244),
        ('minneon', 'M256,135.88', 'M88,334', 101.76, 244),
        ('pixel', 'M248,128', 'M96,332', 108, 244),
        ('minpixel', 'M248,68', 'M104,340', 136, 220),
    ):
        file = drawable / f'ic_launcher_fg_{style}.xml'
        root = ET.parse(file).getroot()
        outer = root.find('group')
        if any(e.get(f'{{{ANDROID}}}name') == 'classic_head_size' for e in outer):
            continue
        children = list(outer)
        first = next(i for i, e in enumerate(children) if e.get(f'{{{ANDROID}}}pathData', '').startswith(first_path))
        last = next(i for i, e in enumerate(children) if e.get(f'{{{ANDROID}}}pathData', '').startswith(last_path))
        ratio = 94.76 / half_width
        head = ET.Element('group', {f'{{{ANDROID}}}{k}': v for k, v in dict(
            name='classic_head_size', scaleX=f'{ratio:.9f}', scaleY=f'{ratio:.9f}',
            translateX=f'{255.2 - 256 * ratio:.9f}', translateY=f'{271.26 - center_y * ratio:.9f}').items()})
        for child in children[first:last]:
            outer.remove(child)
            head.append(child)
        outer.insert(first, head)
        ET.indent(root)
        ET.ElementTree(root).write(file, encoding='utf-8', xml_declaration=True)

    for style in ('neon', 'minneon'):
        file = drawable / f'ic_launcher_fg_{style}.xml'
        root = ET.parse(file).getroot()
        for group in root.iter('group'):
            for child in list(group):
                if child.get(f'{{{ANDROID}}}pathData') in ('M120,12H392', 'M120,500H392', 'M64,140L448,140'):
                    group.remove(child)
                elif style == 'minneon':
                    path = child.get(f'{{{ANDROID}}}pathData')
                    if path == 'M88,88l18,0l-18,18z':
                        child.set(f'{{{ANDROID}}}pathData', 'M136,112l18,0l-18,18z')
                    elif path == 'M424,88l-18,0l18,18z':
                        child.set(f'{{{ANDROID}}}pathData', 'M376,112l-18,0l18,18z')
        ET.indent(root)
        ET.ElementTree(root).write(file, encoding='utf-8', xml_declaration=True)

    file = drawable / 'ic_launcher_fg_minpixel.xml'
    root = ET.parse(file).getroot()
    outer = root.find('group')
    if not any(e.get(f'{{{ANDROID}}}name') == 'nearby_pixel_decor_left' for e in outer):
        left = ET.Element('group', {f'{{{ANDROID}}}name': 'nearby_pixel_decor_left',
            f'{{{ANDROID}}}translateX': '64', f'{{{ANDROID}}}translateY': '80'})
        right = ET.Element('group', {f'{{{ANDROID}}}name': 'nearby_pixel_decor_right',
            f'{{{ANDROID}}}translateX': '-64', f'{{{ANDROID}}}translateY': '80'})
        for child in list(outer):
            path = child.get(f'{{{ANDROID}}}pathData', '')
            destination = left if path.startswith(('M72,56', 'M88,56', 'M80,72')) else right if path.startswith(('M408,56', 'M416,64')) else None
            if destination is not None:
                outer.remove(child)
                destination.append(child)
        outer.insert(0, right)
        outer.insert(0, left)
    ET.indent(root)
    ET.ElementTree(root).write(file, encoding='utf-8', xml_declaration=True)


if __name__ == '__main__':
    update()
