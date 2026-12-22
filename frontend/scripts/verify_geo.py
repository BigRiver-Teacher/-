"""Verify the deployed map tree offline and emit a reproducible coverage report."""
import json
from collections import Counter
from pathlib import Path

from PIL import Image

from build_geo import OUT, bounds, save, validate_geo


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read(path):
    return json.loads(path.read_bytes())


def verify(root=OUT):
    manifest = read(root / 'manifest.json')
    regions = manifest['regions']
    require(manifest['crs'] == 'GCJ-02', 'Unexpected boundary coordinates')
    counts = Counter(n['level'] for n in regions.values())
    spatial = {c for c, n in regions.items() if n['level'] != 'district'}
    for folder, ext in [('boundaries', 'json'), ('terrain', 'json'), ('terrain', 'png')]:
        found = {f.stem for f in (root / folder).glob('*.' + ext)}
        require(found == spatial, f'{folder} {ext} mismatch {found ^ spatial}')
    visited = set()
    report = {}
    missing = []
    zooms = Counter()
    def visit(code):
        node = regions[code]
        require(code not in visited and code == node['adcode'], code)
        visited.add(code)
        children = node['children']
        require(bool(children) == node['hasChildren'], code)
        w, s, e, n = node['bounds']
        x, y = node['center']
        require(70 < w < e < 140 and 0 < s < n < 55 and w <= x <= e and s <= y <= n, code)
        if node['level'] == 'district':
            require(not children, code)
            return 1
        if not children:
            missing.append(dict(adcode=code, name=node['name']))
        features = validate_geo((root / 'boundaries' / f'{code}.json').read_bytes())
        ids = [str(f['properties']['adcode']) for f in features]
        if code == '100000':
            ids.remove('100000_JD')
        require(ids == (children or [code]) and bounds(features) == node['bounds'], code)
        for f in features:
            p = f['properties']
            child = str(p['adcode'])
            if child not in children:
                continue
            child_node = regions[child]
            require(child_node['name'] == p['name'] and child_node['parent'] == code, child)
            require(child_node['level'] == p['level'], child)
            if p['level'] == 'district':
                require(bounds([f]) == child_node['bounds'], child)
        meta = read(root / 'terrain' / f'{code}.json')
        require(meta['adcode'] == code and meta['bounds'] == node['bounds'], code)
        require(meta['crs'] == manifest['crs'] and meta['encoding'] == 'sqrt8', code)
        require(-200 <= meta['minElevation'] < meta['maxElevation'] < 9000, code)
        with Image.open(root / 'terrain' / f'{code}.png') as image:
            require(image.size == (meta['width'], meta['height']) and max(image.size) <= 2048, code)
            require(image.mode == 'L' and image.format == 'PNG', code)
            lo, hi = image.getextrema()
            require(hi > lo, f'Flat DEM {code}')
        zooms[meta['zoom']] += 1
        total = sum(visit(child) for child in children)
        report[code] = dict(name=node['name'], children=len(children), districts=total,
                            zoom=meta['zoom'], pixels=[meta['width'], meta['height']],
                            elevation=[meta['minElevation'], meta['maxElevation']])
        return total

    total = visit('100000')
    require(visited == set(regions) and total == counts['district'], 'Unreachable regions')
    require(counts['province'] == 34 and report['360000']['children'] == 11 and
            report['360000']['districts'] == 100 and report['360100']['districts'] == 9, 'Coverage regression')
    require(report['540100']['elevation'][1] > 6000, 'Clipped plateau')
    require(regions['460300']['bounds'][1] < 10, 'Missing southern islands')
    result = dict(counts=counts, terrain=len(report), zooms=zooms, localOnly=missing,
                  provincesWithChildren=sum(n['hasChildren'] for n in regions.values() if n['level']=='province'),
                  regions=dict(sorted(report.items())))
    print(counts, 'terrain:', len(report), 'local only:', missing)
    return result


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=OUT)
    args = parser.parse_args()
    save(args.root / 'coverage.json', verify(args.root))
