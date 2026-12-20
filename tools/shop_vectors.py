"""Keep shop artwork in its source viewport, with a bounded default drawable size."""
import math
import re


def _simplify(points):
    """Keep dash endpoints and bends to within 0.01 viewport units."""
    if len(points) <= 2:
        return points
    ax, ay = map(float, points[0].split(','))
    bx, by = map(float, points[-1].split(','))
    dx, dy = bx - ax, by - ay
    length2 = dx * dx + dy * dy
    if not length2:
        return points

    def deviation(i):
        x, y = map(float, points[i].split(','))
        t = max(0, min(1, ((x - ax) * dx + (y - ay) * dy) / length2))
        return math.hypot(x - ax - dx * t, y - ay - dy * t)

    pivot = max(range(1, len(points) - 1), key=deviation)
    if deviation(pivot) <= .01:
        return [points[0], points[-1]]
    return _simplify(points[:pivot + 1])[:-1] + _simplify(points[pivot:])


def optimize_vector(file):
    """Only update size attributes and the line segments of the dashed treasure ring."""
    original = file.read_bytes().decode('utf-8')
    xml = original
    dims = re.search(r'android:width="(\d+)dp"\s+android:height="(\d+)dp"', xml)
    if dims:
        w, h = map(int, dims.groups())
        if max(w, h) > 200:
            # Use whole dp and preserve the exact ratio wherever possible.
            unit = math.gcd(w, h)
            multiple = (200 * unit) // max(w, h)
            scale = multiple / unit if multiple else 200 / max(w, h)
            for name, size in [('width', w), ('height', h)]:
                xml = xml.replace(f'android:{name}="{size}dp"',
                                  f'android:{name}="{size * scale:g}dp"', 1)
    if file.stem == 'shop_acc_h_treasure_array':
        for data in re.findall(r'android:pathData="(M[ML0-9.,-]{3000,})"', xml):
            dashed = ''.join('M' + 'L'.join(_simplify(dash.split('L'))) for dash in data.split('M')[1:])
            xml = xml.replace(data, dashed)
    if xml != original:
        file.write_bytes(xml.encode('utf-8'))
