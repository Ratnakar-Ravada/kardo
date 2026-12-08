#!/usr/bin/env python3
"""Verify the signed bundle without printing any card or signing secrets."""
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile


def run(*args):
    return subprocess.run(args, check=True, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout


def main():
    bundle, tool, output = map(Path, sys.argv[1:])
    expected = os.environ['KARDO_UPLOAD_SIGNER_SHA256'].replace(':', '').upper()
    if not re.fullmatch(r'[0-9A-F]{64}', expected):
        raise SystemExit('Expected upload certificate SHA-256 is required.')
    verification = run('jarsigner', '-J-Duser.language=en', '-verify', '-verbose', str(bundle))
    if 'jar verified.' not in verification or 'unsigned entries' in verification:
        raise SystemExit('Bundle signature verification failed.')
    cert = run('keytool', '-J-Duser.language=en', '-printcert', '-jarfile', str(bundle))
    fingerprints = {v.replace(':', '').upper() for v in re.findall(r'SHA256:\s*([0-9A-Fa-f:]+)', cert)}
    if fingerprints != {expected}:
        raise SystemExit('Bundle upload certificate differs from the pinned certificate.')
    run('java', '-jar', str(tool), 'validate', '--bundle=' + str(bundle))
    manifest = ET.fromstring(run('java', '-jar', str(tool), 'dump', 'manifest', '--bundle=' + str(bundle), '--module=base'))
    ns = '{http://schemas.android.com/apk/res/android}'
    sdk = manifest.find('uses-sdk')
    application = manifest.find('application')
    assert manifest.get('package') == 'app.kardo', 'Unexpected application ID'
    assert sdk is not None and int(sdk.get(ns + 'minSdkVersion')) >= 31
    assert int(sdk.get(ns + 'targetSdkVersion')) >= 36
    assert application is not None and application.get(ns + 'debuggable', 'false') == 'false'
    assert application.get(ns + 'allowBackup') == 'false', 'Backup must stay disabled'
    permissions = {item.get(ns + 'name') for item in manifest if item.tag.startswith('uses-permission')}
    assert 'android.permission.INTERNET' not in permissions, 'Offline app must not request Internet access'
    with zipfile.ZipFile(bundle) as archive:
        for entry in archive.namelist():
            if not re.match(r'base/lib/(arm64-v8a|x86_64)/.+\.so$', entry):
                continue
            data = archive.read(entry)
            assert data[:5] == b'\x7fELF\x02', 'Expected ELF64 native library'
            endian = '<' if data[5] == 1 else '>'
            offset = struct.unpack_from(endian + 'Q', data, 32)[0]
            size, count = struct.unpack_from(endian + 'HH', data, 54)
            for index in range(count):
                start = offset + size * index
                if struct.unpack_from(endian + 'I', data, start)[0] == 1:
                    assert struct.unpack_from(endian + 'Q', data, start + 48)[0] >= 16384, 'Native library is not 16 KB aligned'
    digest = hashlib.sha256(bundle.read_bytes()).hexdigest()
    metadata = {'package': 'app.kardo', 'versionCode': int(manifest.get(ns + 'versionCode')), 'versionName': manifest.get(ns + 'versionName'), 'sourceCommit': os.environ['KARDO_SOURCE_SHA'], 'uploadSignerSha256': expected, 'sha256': digest}
    output.mkdir(exist_ok=True)
    (output / 'manifest.json').write_text(json.dumps(metadata, indent=2) + '\n')
    (output / 'SHA256SUMS').write_text(digest + '  kardo.aab\n')
    print('Verified signed offline bundle, API level and 16 KB native alignment.')


if __name__ == '__main__':
    main()
