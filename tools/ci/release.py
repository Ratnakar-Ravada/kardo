#!/usr/bin/env python3
"""Keyless build orchestration and closed-track-only Play publication."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request


def api(method, url, token, body=None, content_type='application/json', timeout=300):
    data = json.dumps(body).encode() if isinstance(body, (dict, list)) else body
    request = urllib.request.Request(url, data=data, method=method, headers={'Authorization': 'Bearer ' + token, 'Content-Type': content_type})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            return json.loads(raw) if raw and 'json' in response.headers.get('Content-Type', '') else raw
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode(errors='replace')
        raise SystemExit(f'Cloud request failed ({exc.code}): {detail[:1500]}') from None


def cloud_token():
    return subprocess.check_output(['gcloud', 'auth', 'print-access-token'], text=True).strip()


def regional_build_url(project, region, build_id):
    if not isinstance(build_id, str) or not re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', build_id):
        raise SystemExit('Cloud Build did not return a valid build identity.')
    return f'https://cloudbuild.googleapis.com/v1/projects/{project}/locations/{region}/builds/{build_id}'


def wait_for_build(project, region, build_id):
    url = regional_build_url(project, region, build_id)
    deadline = time.monotonic() + 2700
    pending = {'PENDING', 'QUEUED', 'WORKING'}
    failed = {'FAILURE', 'INTERNAL_ERROR', 'TIMEOUT', 'CANCELLED', 'EXPIRED'}
    try:
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError('Cloud build did not finish within 45 minutes.')
            result = api('GET', url, cloud_token(), timeout=min(300, remaining))
            if time.monotonic() > deadline:
                raise TimeoutError('Cloud build did not finish within 45 minutes.')
            status = result.get('status')
            if status == 'SUCCESS':
                return result
            if status in failed:
                raise RuntimeError('Cloud build failed: ' + status)
            if status not in pending:
                raise RuntimeError('Cloud build returned an unexpected status: ' + str(status))
            time.sleep(min(20, max(0, deadline - time.monotonic())))
    except BaseException:
        # Cleanup must not hide the polling/build error, including a timeout or cancellation.
        try:
            api('POST', url + ':cancel', cloud_token(), {})
        except BaseException:
            pass
        raise


def context():
    if os.environ.get('GITHUB_ACTIONS') == 'true':
        assert os.environ.get('GITHUB_REPOSITORY') == 'Ratnakar-Ravada/kardo'
        assert os.environ.get('GITHUB_REF') == 'refs/heads/main'
        assert os.environ.get('GITHUB_EVENT_NAME') in {'push', 'workflow_dispatch'}
    sha = subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip()
    assert re.fullmatch(r'(?:[0-9a-f]{40}|[0-9a-f]{64})', sha)
    assert not os.environ.get('GITHUB_SHA') or os.environ['GITHUB_SHA'] == sha
    files = subprocess.check_output(['git', 'ls-tree', '-r', '--name-only', sha], text=True).splitlines()
    forbidden = [name for name in files if name.startswith(('.release/', 'release-output/')) or name.endswith(('.jks', '.keystore', '.aab', '.apk')) or Path(name).name == 'local.properties' or Path(name).name.startswith('gha-creds-')]
    assert not forbidden, 'Release source contains a private or generated file'
    return sha


def build():
    sha = context()
    project = os.environ['KARDO_GCP_PROJECT']
    region = os.environ.get('KARDO_GCP_REGION', 'asia-south1')
    signer = os.environ['KARDO_UPLOAD_SIGNER_SHA256'].replace(':', '').upper()
    assert re.fullmatch(r'[a-z][a-z0-9-]{4,28}[a-z0-9]', project)
    assert re.fullmatch(r'[a-z]+-[a-z]+[0-9]', region)
    assert re.fullmatch(r'[A-F0-9]{64}', signer)
    run_id = os.environ.get('GITHUB_RUN_ID', str(int(time.time())))
    attempt = os.environ.get('GITHUB_RUN_ATTEMPT', '1')
    assert re.fullmatch(r'[0-9]+', run_id) and re.fullmatch(r'[0-9]+', attempt)
    prefix = f'runs/{run_id}-{attempt}-{sha[:12]}'
    source_bucket = project + '-kardo-source'
    artifact_bucket = project + '-kardo-artifacts'
    with tempfile.TemporaryDirectory() as temporary:
        source = Path(temporary) / 'source.tar.gz'
        subprocess.run(['git', 'archive', '--format=tar.gz', '--output=' + str(source), sha], check=True)
        name = prefix + '/source.tar.gz'
        upload = f'https://storage.googleapis.com/upload/storage/v1/b/{source_bucket}/o?' + urllib.parse.urlencode({'uploadType': 'media', 'name': name, 'ifGenerationMatch': 0})
        uploaded = api('POST', upload, cloud_token(), source.read_bytes(), 'application/gzip')
    config = json.loads(Path('infra/cloudbuild/release.json').read_text())
    config['source'] = {'storageSource': {'bucket': source_bucket, 'object': name, 'generation': uploaded['generation']}}
    config['serviceAccount'] = f'projects/{project}/serviceAccounts/kardo-android-build@{project}.iam.gserviceaccount.com'
    config['options']['pool'] = {'name': f'projects/{project}/locations/{region}/workerPools/kardo-android'}
    config['substitutions'] = {'_RUN_PATH': prefix, '_SOURCE_SHA': sha, '_SIGNER_SHA256': signer}
    operation = api('POST', f'https://cloudbuild.googleapis.com/v1/projects/{project}/locations/{region}/builds', cloud_token(), config)
    build_id = operation.get('metadata', {}).get('build', {}).get('id')
    regional_build_url(project, region, build_id)
    Path('.release-build.json').write_text(json.dumps({'project': project, 'region': region, 'buildId': build_id}))
    print('Cloud build submitted for ' + sha, flush=True)
    wait_for_build(project, region, build_id)
    output = Path('release-output')
    output.mkdir(exist_ok=True)
    for filename in ('kardo.aab', 'manifest.json', 'SHA256SUMS'):
        name = urllib.parse.quote(prefix + '/' + filename, safe='')
        content = api('GET', f'https://storage.googleapis.com/storage/v1/b/{artifact_bucket}/o/{name}?alt=media', cloud_token())
        # GCS may label manifest JSON as application/json.
        (output / filename).write_bytes(json.dumps(content).encode() if isinstance(content, dict) else content)
    verify_output(output, sha)
    print('Verified release files downloaded to release-output/.')


def verify_output(output, sha):
    metadata = json.loads((output / 'manifest.json').read_text())
    assert metadata['package'] == 'app.kardo'
    assert metadata['sourceCommit'] == sha
    assert metadata['uploadSignerSha256'] == os.environ['KARDO_UPLOAD_SIGNER_SHA256'].replace(':', '').upper()
    assert hashlib.sha256((output / 'kardo.aab').read_bytes()).hexdigest() == metadata['sha256']
    return metadata


def publish():
    sha = context()
    output = Path('release-output')
    metadata = verify_output(output, sha)
    token = os.environ['KARDO_PLAY_ACCESS_TOKEN']
    base = 'https://androidpublisher.googleapis.com/androidpublisher/v3/applications/app.kardo/edits'
    edit = api('POST', base, token, {})['id']
    try:
        # No production track or tester management permissions are needed.
        tracks = api('GET', base + '/' + edit + '/tracks', token).get('tracks', [])
        existing = [int(code) for track in tracks for release in track.get('releases', []) for code in release.get('versionCodes', [])]
        existing += [int(item['versionCode']) for item in api('GET', base + '/' + edit + '/bundles', token).get('bundles', [])]
        existing += [int(item['versionCode']) for item in api('GET', base + '/' + edit + '/apks', token).get('apks', [])]
        if existing and metadata['versionCode'] <= max(existing):
            raise RuntimeError('Increment versionCode above all existing Play tracks before releasing.')
        upload_base = 'https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/app.kardo/edits/' + edit + '/bundles?uploadType=media'
        bundle = api('POST', upload_base, token, (output / 'kardo.aab').read_bytes(), 'application/octet-stream')
        assert int(bundle['versionCode']) == metadata['versionCode']
        assert bundle['sha256'].lower() == metadata['sha256'].lower()
        release = {'name': metadata['versionName'] + ' (' + str(metadata['versionCode']) + ')', 'versionCodes': [str(metadata['versionCode'])], 'status': 'completed'}
        api('PUT', base + '/' + edit + '/tracks/alpha', token, {'track': 'alpha', 'releases': [release]})
        api('POST', base + '/' + edit + ':validate', token, {})
        api('POST', base + '/' + edit + ':commit', token, {})
        print('Submitted Kardo to the closed Alpha track. Google review may still be pending.')
    except BaseException:
        try:
            api('DELETE', base + '/' + edit, token)
        except BaseException:
            pass
        raise


def cancel():
    state = Path('.release-build.json')
    if not state.exists():
        return
    data = json.loads(state.read_text())
    project, region, build_id = (data[name] for name in ('project', 'region', 'buildId'))
    assert project == os.environ['KARDO_GCP_PROJECT']
    assert re.fullmatch(r'[a-z]+-[a-z]+[0-9]', region)
    assert re.fullmatch(r'[a-zA-Z0-9-]+', build_id)
    build_url = f'https://cloudbuild.googleapis.com/v1/projects/{project}/locations/{region}/builds/{build_id}'
    build = api('GET', build_url, cloud_token())
    if build.get('status') in ('PENDING', 'QUEUED', 'WORKING'):
        api('POST', build_url + ':cancel', cloud_token(), {})


if __name__ == '__main__':
    {'build': build, 'publish': publish, 'cancel': cancel}[sys.argv[1]]()
