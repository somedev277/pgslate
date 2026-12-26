"""Convierte íconos SVG de Lucide en vector drawables de Android (trazo 2, extremos redondos)."""
import re, sys, xml.etree.ElementTree as ET
from pathlib import Path

def f(v): return float(v or 0)

def shape_to_d(el):
    tag = el.tag.split('}')[-1]
    a = el.attrib
    if tag == 'path': return a['d']
    if tag in ('circle', 'ellipse'):
        cx, cy = f(a.get('cx')), f(a.get('cy'))
        rx = f(a.get('r') or a.get('rx')); ry = f(a.get('r') or a.get('ry'))
        return f"M{cx-rx},{cy}a{rx},{ry} 0 1,0 {2*rx},0a{rx},{ry} 0 1,0 {-2*rx},0"
    if tag == 'rect':
        x, y, w, h = f(a.get('x')), f(a.get('y')), f(a['width']), f(a['height'])
        rx = f(a.get('rx') or a.get('ry')); ry = f(a.get('ry') or a.get('rx'))
        if rx == 0: return f"M{x},{y}h{w}v{h}h{-w}z"
        return (f"M{x+rx},{y}h{w-2*rx}a{rx},{ry} 0 0 1 {rx},{ry}v{h-2*ry}a{rx},{ry} 0 0 1 {-rx},{ry}"
                f"h{-(w-2*rx)}a{rx},{ry} 0 0 1 {-rx},{-ry}v{-(h-2*ry)}a{rx},{ry} 0 0 1 {rx},{-ry}z")
    if tag == 'line':
        return f"M{a['x1']},{a['y1']}L{a['x2']},{a['y2']}"
    if tag in ('polyline', 'polygon'):
        pts = re.split(r'[\s,]+', a['points'].strip())
        pairs = [f"{pts[i]},{pts[i+1]}" for i in range(0, len(pts), 2)]
        return "M" + "L".join(pairs) + ("z" if tag == 'polygon' else "")
    return None

def convert(svg_path, out_path):
    root = ET.parse(svg_path).getroot()
    paths = []
    for el in root.iter():
        d = shape_to_d(el) if el is not root else None
        if d: paths.append(d)
    body = "\n".join(
        f'    <path android:pathData="{d}" android:strokeColor="#FF000000" android:strokeWidth="2" '
        f'android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>' for d in paths)
    out_path.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<!-- Lucide (ISC), convertido con tools/lucide2vector.py -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" '
        'android:viewportWidth="24" android:viewportHeight="24">\n' + body + '\n</vector>\n')

if __name__ == '__main__':
    src, dst = Path(sys.argv[1]), Path(sys.argv[2])
    for name in sys.argv[3:]:
        convert(src / f"{name}.svg", dst / f"lc_{name.replace('-', '_')}.xml")
