"""Build local Terrarium DEMs. Run build_geo.py first. See docs for CRS and attribution."""
import argparse
import hashlib
import io
import json
import math
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

import numpy as np
from PIL import Image

from build_geo import OUT, ROOT, CACHE, atomic, download, save

BUCKETS = ['https://elevation-tiles-prod.s3.amazonaws.com/terrarium/',
           'https://s3.amazonaws.com/elevation-tiles-prod/terrarium/',
           'https://elevation-tiles-prod.s3.us-east-1.amazonaws.com/terrarium/']
TERRAIN = OUT / 'terrain'


def mercator_y(lat):
    return (1 - np.arcsinh(np.tan(np.radians(lat))) / np.pi) / 2


def plan(node):
    w, s, e, n = node['bounds']
    span = max((e - w) / 360, mercator_y(s) - mercator_y(n))
    level = node['level']
    lo, hi, target = {'country': (6, 6, 2048), 'province': (8, 9, 1750), 'city': (9, 11, 1400)}[level]
    z = min(hi, max(lo, round(math.log2(target / (256 * span)))))
    if node['adcode'] == '360000':
        z = 9
    size = 2 ** z
    # Include the border needed for datum alignment and bilinear interpolation.
    pad = .012 + 360 / (256 * size)
    xs = range(int((w - pad + 180) / 360 * size), int((e + pad + 180) / 360 * size) + 1)
    ys = range(int(mercator_y(n + pad) * size), int(mercator_y(s - pad) * size) + 1)
    return [f'{z}/{x}/{y}.png' for y in ys for x in xs]


def validate_png(data):
    with Image.open(io.BytesIO(data)) as image:
        if image.size != (256, 256) or image.format != 'PNG':
            raise ValueError('Invalid Terrarium tile')
        image.verify()


def fetch_tiles(plans, jobs, refresh):
    paths = list(dict.fromkeys(path for tiles in plans.values() for path in tiles))
    print('Unique tiles:', len(paths), flush=True)
    errors = []
    with ThreadPoolExecutor(jobs) as pool:
        futures = {pool.submit(download, CACHE / path, [url + path for url in BUCKETS],
                               validate_png, refresh): path for path in paths}
        for i, future in enumerate(as_completed(futures), 1):
            if future.exception():
                errors.append(futures[future])
                print('FAILED', futures[future], future.exception(), flush=True)
            if i % 100 == 0:
                print(i, '/', len(paths), 'failed:', len(errors), flush=True)
    save(CACHE / 'failures.json', errors)
    return errors


def source_grid(tiles):
    z = int(tiles[0].split('/')[0])
    coords = [(int(p.split('/')[1]), int(p.split('/')[2][:-4])) for p in tiles]
    x0, y0 = coords[0]
    x1, y1 = coords[-1]
    height = np.empty(((y1 - y0 + 1)*256, (x1 - x0 + 1)*256), np.float32)
    for (x, y), path in zip(coords, tiles):
        with Image.open(CACHE / path) as tile:
            rgb = np.asarray(tile.convert('RGB'), np.float32)
        i, j = (y-y0)*256, (x-x0)*256
        height[i:i+256, j:j+256] = rgb[:, :, 0]*256 + rgb[:, :, 1] + rgb[:, :, 2]/256 - 32768
    world = 256 * 2**z
    return height, lambda lon: (lon + 180)/360 * world - x0*256 - .5, lambda lat: mercator_y(lat)*world - y0*256 - .5


def bilinear(grid, x, y):
    ix, iy = np.floor(x).astype(int), np.floor(y).astype(int)
    if ix.min() < 0 or iy.min() < 0 or ix.max()+1 >= grid.shape[1] or iy.max()+1 >= grid.shape[0]:
        raise ValueError('Source grid does not cover output extent')
    u, v = x - ix, y - iy
    a = grid[iy, ix]*(1-u) + grid[iy, ix+1]*u
    b = grid[iy+1, ix]*(1-u) + grid[iy+1, ix+1]*u
    return a*(1-v) + b*v


def wgs84(lon, lat):
    """Approximate inverse offset for mainland GCJ-02 sampling, in degrees."""
    x, y = lon - 105, lat - 35
    pi, sin = np.pi, np.sin
    ripple = (20*sin(6*x*pi) + 20*sin(2*x*pi)) * (2/3)
    dy = -100 + 2*x + 3*y + .2*y*y + .1*x*y + .2*np.sqrt(abs(x)) + ripple
    dy += (20*sin(y*pi) + 40*sin(y*pi/3) + 160*sin(y*pi/12) + 320*sin(y*pi/30)) * (2/3)
    dx = 300 + x + 2*y + .1*x*x + .1*x*y + .1*np.sqrt(abs(x)) + ripple
    dx += (20*sin(x*pi) + 40*sin(x*pi/3) + 150*sin(x*pi/12) + 300*sin(x*pi/30)) * (2/3)
    rad = np.radians(lat)
    a, ee = 6378245., .006693421622965943
    magic = 1 - ee * sin(rad)**2
    return (lon - np.degrees(dx*np.sqrt(magic)/(a*np.cos(rad))),
            lat - np.degrees(dy*magic**1.5/(a*(1-ee))))


def jiangxi_grid():
    folder = ROOT / 'src/assets/geo'
    meta = json.loads((folder / 'jiangxi-dem.json').read_bytes())
    w, s, e, n = meta['bounds']
    with Image.open(folder / 'jiangxi-dem.png') as image:
        grid = (np.asarray(image.convert('L'), np.float32)/255)**2 * meta['maxElevation']
    return grid, lambda lon: (lon-w)/(e-w)*grid.shape[1]-.5, lambda lat: (n-lat)/(n-s)*grid.shape[0]-.5


def build(node, tiles):
    code = node['adcode']
    zoom = int(tiles[0].split('/')[0])
    w, s, e, n = node['bounds']
    width_px = (e-w)/360 * 256 * 2**zoom
    height_px = (mercator_y(s) - mercator_y(n)) * 256 * 2**zoom
    scale = min(1., 2048/max(width_px, height_px))
    width, height = [max(2, round(d*scale)) for d in (width_px, height_px)]
    reuse = code == '360000'
    if reuse:
        width, height = 1648, 1877
        old, old_x, old_y = jiangxi_grid()
    grid, tx, ty = source_grid(tiles)
    # Ignore seabed relief. Preserve the below-sea-level Turpan depression.
    if code[:2] != '65' and code != '100000':
        np.maximum(grid, 0, out=grid)
    else:
        np.maximum(grid, -160, out=grid)
    dem = np.empty((height, width), np.float32)
    x = w + (np.arange(width)[None, :] + .5) * (e-w)/width
    y = n - (np.arange(height)[:, None] + .5) * (n-s)/height
    for start in range(0, height, 128):
        rows = slice(start, start+128)
        lon, lat = wgs84(x, y[rows])
        values = bilinear(grid, tx(lon), ty(lat))
        if reuse:
            # The old raster is WGS84, zero masked outside Jiangxi, with a 2200 m ceiling.
            previous = bilinear(old, old_x(lon), old_y(lat))
            valid = (previous > 0) & (previous < 2199) & (abs(previous-values) < 45)
            values[valid] = previous[valid]
        dem[rows] = values
    low, high = math.floor(float(dem.min())), math.ceil(float(dem.max()))
    span = max(1, high-low)
    pixels = np.rint(np.sqrt((dem-low)/span)*255).astype(np.uint8)
    stream = io.BytesIO()
    Image.fromarray(pixels).save(stream, format='PNG', compress_level=6)
    atomic(TERRAIN / f'{code}.png', stream.getvalue())
    meta = dict(adcode=code, bounds=node['bounds'], width=width, height=height,
                minElevation=low, maxElevation=low+span, encoding='sqrt8', crs='GCJ-02',
                source='AWS Open Data Terrain Tiles (Terrarium)', zoom=zoom, reusedJiangxi=reuse)
    save(TERRAIN / f'{code}.json', meta)
    print(code, node['name'], zoom, width, height, low, high, flush=True)


def update(node, tiles, refresh):
    # Fingerprint sources per region, including code changes, to resume interrupted encoding.
    code = node['adcode']
    stamp = CACHE / 'built' / f'{code}.json'
    outputs = [TERRAIN / f'{code}.png', TERRAIN / f'{code}.json']
    sources = [CACHE / tile for tile in tiles]
    if code == '360000':
        sources.extend((ROOT / 'src/assets/geo').glob('jiangxi-dem.*'))
    checksum = hashlib.sha256(Path(__file__).read_bytes())
    checksum.update(json.dumps(node, sort_keys=True).encode())
    for path in sources:
        checksum.update(path.read_bytes())
    fingerprint = checksum.hexdigest()
    if not refresh and stamp.exists() and all(p.exists() for p in outputs):
        if stamp.read_bytes() == signature(fingerprint, outputs):
            return
    build(node, tiles)
    atomic(stamp, signature(fingerprint, outputs))


def signature(fingerprint, outputs):
    hashes = [hashlib.sha256(p.read_bytes()).hexdigest() for p in outputs]
    return json.dumps([fingerprint, *hashes]).encode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jobs', type=int, default=12)
    parser.add_argument('--refresh', action='store_true')
    parser.add_argument('--download-only', action='store_true')
    parser.add_argument('codes', nargs='*', help='Optional adcodes to rebuild')
    args = parser.parse_args()
    nodes = json.loads((OUT / 'manifest.json').read_bytes())['regions']
    codes = args.codes or [c for c, n in nodes.items() if n['level'] != 'district']
    if any(c not in nodes or nodes[c]['level'] == 'district' for c in codes):
        parser.error('Specify country, province or city adcodes only')
    plans = {c: plan(nodes[c]) for c in codes}
    failures = fetch_tiles(plans, args.jobs, args.refresh)
    if not args.download_only:
        for code, tiles in plans.items():
            if not set(failures).intersection(tiles):
                update(nodes[code], tiles, args.refresh)
    if failures:
        raise SystemExit(f'Tile failures listed in {CACHE / "failures.json"}. Rerun to resume.')
    if not args.download_only and not args.codes:
        from verify_geo import verify
        save(OUT / 'coverage.json', verify())


if __name__ == '__main__':
    main()
