"""Check public production downloads against the published signed assets."""
import hashlib
import json
import sys
from pathlib import Path
from urllib.request import urlopen

base = 'https://cdn.appsvc.net/apk/bud-os/'
version = json.loads(Path('devices/d10-update/release.json').read_text())
for device, suffix in [('d10', '_d10'), ('generic', '')]:
    path = Path('dist') / f"BudOS-{version['versionName']}-{device}.apk"
    expected = hashlib.sha256(path.read_bytes()).hexdigest()
    with urlopen(base + 'release' + suffix + '.json', timeout=20) as response:
        info = json.load(response)
    for field, value in dict(versionName=version['versionName'], versionCode=version['versionCode'],
                             channel='release', device=device, package='net.appsvc.bud', available=True,
                             commitId=sys.argv[1], size=path.stat().st_size, sha256=expected).items():
        if info.get(field) != value:
            sys.exit(f'{device}: CDN metadata mismatch for {field}')
    with urlopen(base + 'r' + suffix + '.apk', timeout=60) as response:
        digest = hashlib.sha256(response.read(path.stat().st_size + 1)).hexdigest()
    if digest != expected:
        sys.exit(f'{device}: CDN checksum mismatch')
    print('Verified CDN', device, path.stat().st_size, digest)
