"""Build offline DataV collections and the adcode hierarchy. Python 3.10+."""
import argparse
import json
import threading
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import requests

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'public/geo'
CACHE = ROOT / '.build-check/geo'
DATAV = 'https://geo.datav.aliyun.com/areas_v3/bound/{}_full.json'
LOCAL = threading.local()


def atomic(path, data):
    if path.exists() and path.read_bytes() == data:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_suffix(path.suffix + '.part')
    temp.write_bytes(data)
    temp.replace(path)


def save(path, obj):
    atomic(path, json.dumps(obj, ensure_ascii=False, separators=(',', ':'), allow_nan=False).encode())


def download(path, urls, validate, refresh=False, missing_ok=False):
    if path.exists() and not refresh:
        try:
            return validate(path.read_bytes())
        except (ValueError, OSError, KeyError):
            pass
    if not hasattr(LOCAL, 'session'):
        LOCAL.session = requests.Session()
    for attempt in range(5):
        try:
            response = LOCAL.session.get(urls[attempt % len(urls)], timeout=(8, 25))
            if missing_ok and response.status_code == 404:
                return None
            response.raise_for_status()
            value = validate(response.content)
            atomic(path, response.content)
            return value
        except (requests.RequestException, ValueError, OSError, KeyError):
            if attempt == 4:
                raise
            time.sleep(2 ** attempt)


def bounds(features):
    def points():
        for f in features:
            geom = f['geometry']
            coords = geom['coordinates']
            for poly in ([coords] if geom['type'] == 'Polygon' else coords):
                yield from poly[0]
    xs, ys = zip(*points())
    return [min(xs), min(ys), max(xs), max(ys)]


def validate_geo(data):
    geo = json.loads(data)
    if geo['type'] != 'FeatureCollection' or not geo['features']:
        raise ValueError('Empty collection')
    for f in geo['features']:
        if f['geometry']['type'] not in ('Polygon', 'MultiPolygon'):
            raise ValueError('Invalid geometry')
    return geo['features']


def build(jobs, refresh):
    nodes = {'100000': dict(adcode='100000', name='中国', level='country', parent=None, center=[104, 35])}
    queue = [('100000', None)]
    missing = []

    def fetch(pair):
        code, parent_feature = pair
        path = CACHE / 'datav' / f'{code}.json'
        absent = path.with_suffix('.missing')
        features = None
        if refresh or not absent.exists():
            features = download(path, [DATAV.format(code)], validate_geo, refresh, missing_ok=bool(parent_feature))
            if features:
                absent.unlink(missing_ok=True)
        if not features:
            if parent_feature['properties'].get('childrenNum'):
                raise ValueError(f'{code} unexpectedly missing children, check DataV')
            atomic(absent, b'404')
            return code, [parent_feature], []
        children = [f for f in features if f['properties'].get('name') and str(f['properties']['adcode']).isdigit()]
        if not children:
            raise ValueError(f'{code} no administrative divisions')
        return code, features, children

    with ThreadPoolExecutor(jobs) as pool:
        while queue:
            batch, queue = queue, []
            for code, features, children in pool.map(fetch, batch):
                node = nodes[code]
                if not children:
                    missing.append(code)
                node.update(bounds=bounds(features), hasChildren=bool(children), children=[])
                for feature in children:
                    p = feature['properties']
                    child = str(p['adcode'])
                    if child in nodes or len(child) != 6 or p['level'] not in ('province', 'city', 'district'):
                        raise ValueError((code, p))
                    # DataV labels directly administered county-level units as cities.
                    if p['level'] == 'city' and child[2:4] == '90':
                        p['level'] = 'district'
                    node['children'].append(child)
                    bbox = bounds([feature])
                    center = p.get('center') or p.get('centroid') or [(bbox[0]+bbox[2])/2, (bbox[1]+bbox[3])/2]
                    if not (bbox[0] <= center[0] <= bbox[2] and bbox[1] <= center[1] <= bbox[3]):
                        center = p.get('centroid') or [(bbox[0]+bbox[2])/2, (bbox[1]+bbox[3])/2]
                        p['center'] = center
                    nodes[child] = dict(adcode=child, name=p['name'], parent=code, level=p['level'],
                                        center=center, bounds=bbox, children=[], hasChildren=False)
                    if p['level'] != 'district':
                        queue.append((child, feature))
                save(OUT / 'boundaries' / f'{code}.json', dict(type='FeatureCollection', features=features))
                print(code, node['name'], len(children), flush=True)
    counts = Counter(n['level'] for n in nodes.values())
    jiangxi = nodes['360000']['children']
    counties = sum(len(nodes[c]['children']) for c in jiangxi)
    if (counts['province'], len(jiangxi), counties, len(nodes['360100']['children'])) != (34, 11, 100, 9):
        raise ValueError('Unexpected province or Jiangxi coverage')
    save(OUT / 'manifest.json', dict(crs='GCJ-02', source=DATAV, regions=nodes))
    print(counts, 'fallback:', missing, 'Jiangxi:', len(jiangxi), counties)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jobs', type=int, default=8)
    parser.add_argument('--refresh', action='store_true', help='Refresh cached DataV responses')
    args = parser.parse_args()
    build(args.jobs, args.refresh)
