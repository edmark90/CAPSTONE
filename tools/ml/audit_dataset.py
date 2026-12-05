"""Read-only ZIP audit. No extraction, training, or metric claims."""
import argparse
import csv
import hashlib
import io
import json
import re
import zipfile
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from PIL import Image, ImageOps


def family(name):
    stem = Path(name).stem.casefold()
    stem = re.sub(r'\.rf\.[a-z0-9]+$', '', stem)
    return re.split(r'[_ -](?:flipped|rotated|shifted|zoomed|cropped|augmented|bright|brightness|contrast|sheared)(?:[_ -]|$)', stem, maxsplit=1)[0]


def main():
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument('zip')
    parser.add_argument('output')
    args = parser.parse_args()
    output = Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.zip) as archive:
        names = [n for n in archive.namelist() if Path(n).suffix.lower() in {'.jpg', '.jpeg', '.png', '.bmp'} and not any(p.startswith('.') or p == '__MACOSX' for p in Path(n).parts)]

        def audit(name):
            try:
                with Image.open(io.BytesIO(archive.read(name))) as src:
                    image = ImageOps.exif_transpose(src).convert('RGB')
                    digest = hashlib.sha256(str((image.height, image.width, 3)).encode() + image.tobytes()).hexdigest()
                    return name, Path(name).parent.name, digest, image.width, image.height, ''
            except Exception as exc:
                return name, Path(name).parent.name, '', 0, 0, str(exc)

        with ThreadPoolExecutor(max_workers=4) as pool:
            rows = []
            for i, row in enumerate(pool.map(audit, names)):
                rows.append(row)
                if (i + 1) % 2000 == 0:
                    print(f'Audited {i + 1}/{len(names)}', flush=True)
    hashes = defaultdict(list)
    for row in rows:
        if row[2]:
            hashes[row[2]].append(row)
    conflicts = {h: group for h, group in hashes.items() if len({r[1] for r in group}) > 1}
    counts = Counter(r[1] for r in rows)
    families = {c: len({family(r[0]) for r in rows if r[1] == c}) for c in counts}
    opaque = {c: sum(bool(re.search(r'[_ -]augmented\d+$', Path(r[0]).stem, re.I)) for r in rows if r[1] == c) for c in counts}
    summary = {'images': len(rows), 'corrupt': sum(bool(r[-1]) for r in rows),
               'duplicate_copies': sum(len(g) - 1 for g in hashes.values()),
               'conflicting_label_hash_groups': len(conflicts), 'class_counts': counts,
               'filename_source_family_counts': families, 'opaque_augmented_counts': opaque,
               'limitations': 'Exact pixel audit only. Visual labels and independent plant/session provenance require review.'}
    (output / 'dataset_audit_summary.json').write_text(json.dumps(summary, indent=2), encoding='utf-8')
    with (output / 'dataset_audit.csv').open('w', newline='', encoding='utf-8') as stream:
        writer = csv.writer(stream)
        writer.writerow(['path', 'class', 'sha256', 'width', 'height', 'error'])
        writer.writerows(rows)
    with (output / 'conflicting_labels.csv').open('w', newline='', encoding='utf-8') as stream:
        writer = csv.writer(stream)
        writer.writerow(['sha256', 'path', 'class'])
        writer.writerows((h, r[0], r[1]) for h, group in conflicts.items() for r in group)
    print(json.dumps(summary, indent=2))


if __name__ == '__main__':
    main()
