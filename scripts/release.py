"""ZaoTing release gates. Only scripts/sign-release.ps1 ever opens the signing key."""
import argparse
import functools
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

REPO = 'lizubian/ZaoTing'
CERT = '9ea09d9564f19ec03d7034fb55437596d49deb6901912d881c38abf79982c8ce'
PACKAGE = 'org.zaoting.recorder'
CI = '.github/workflows/android.yml'
UNSIGNED = 'app-release-unsigned.apk'
LIMIT = 64 * 1024 * 1024
ROOT = Path(__file__).resolve().parents[1]


def require(ok, why):
    if not ok:
        raise ValueError(why)


def version(tag):
    require(re.fullmatch(r'v(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})', tag),
            'Expected vMAJOR.MINOR.PATCH, without leading zeroes.')
    parts = tuple(map(int, tag[1:].split('.')))
    require(parts[0] <= 2099, 'Version exceeds Android versionCode range.')
    return parts


def check_tag(tag):
    require(version(tag) > (1, 2, 0), 'Choose a version newer than v1.2.0.')
    commit = git('rev-parse', '--verify', f'refs/tags/{tag}^{{commit}}')
    git('merge-base', '--is-ancestor', commit, 'refs/remotes/origin/main')
    return commit


def digest(data):
    return hashlib.sha256(data).hexdigest()


def file_hash(path):
    return digest(path.read_bytes())


def git(*args):
    return subprocess.check_output(['git', *args], cwd=ROOT, text=True, encoding='utf-8').strip()


@functools.lru_cache(maxsize=1)
def github_cli():
    """Use the runner's token or a local GitHub CLI / Git Credential Manager session."""
    exe = shutil.which('gh')
    if not exe:
        bundled = ROOT / '.local/gh/bin/gh.exe'
        require(bundled.is_file() and file_hash(bundled) ==
                '0f91a3524706cd8dd4842ba269d972952683e5380dbf73c86330195e7a6e8cab',
                'Install GitHub CLI and run gh auth login.')
        exe = str(bundled)
    env = dict(os.environ, GH_HOST='github.com', GH_PROMPT_DISABLED='1', GH_NO_UPDATE_NOTIFIER='1')
    if not env.get('GH_TOKEN') and not env.get('GITHUB_TOKEN'):
        if subprocess.run([exe, 'auth', 'status', '--hostname', 'github.com'], env=env,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
            credentials = subprocess.run(
                ['git', '-c', 'credential.helper=', '-c', 'credential.helper=manager',
                 '-c', 'credential.interactive=false', 'credential', 'fill'],
                input=b'protocol=https\nhost=github.com\nusername=lizubian\n\n',
                env=dict(env, GCM_INTERACTIVE='never', GIT_TERMINAL_PROMPT='0'),
                stdout=subprocess.PIPE, check=True).stdout
            fields = dict(line.split(b'=', 1) for line in credentials.splitlines() if b'=' in line)
            env['GH_TOKEN'] = fields[b'password'].decode('ascii')
    return exe, env


def gh(*args, data=None):
    exe, env = github_cli()
    return subprocess.check_output([exe, *args], input=data, env=env, cwd=ROOT)


def api(route, method='GET', body=None):
    args = ['api', '--method', method, f'repos/{REPO}/{route}']
    if body is None:
        return json.loads(gh(*args))
    return json.loads(gh(*args, '--input', '-', data=json.dumps(body).encode()))


def binary(route):
    # Actions always redirects ZIP downloads and rejects the Releases binary media type.
    headers = ['-H', 'Accept: application/octet-stream'] if route.startswith('releases/assets/') else []
    return gh('api', f'repos/{REPO}/{route}', *headers)


def tool(name, *args):
    sdk = Path(os.environ.get('ANDROID_HOME') or os.environ['ANDROID_SDK_ROOT'])
    suffix = ('.bat' if name == 'apksigner' else '.exe') if os.name == 'nt' else ''
    exe = sdk / 'build-tools' / '35.0.0' / (name + suffix)
    return subprocess.check_output([str(exe), *map(str, args)], encoding='utf-8', errors='replace')


def verify_identity(apk, tag):
    major, minor, patch = version(tag)
    code = major * 1000000 + minor * 1000 + patch
    badging = tool('aapt', 'dump', 'badging', apk)
    expected = f"package: name='{PACKAGE}' versionCode='{code}' versionName='{tag[1:]}'"
    require(badging.startswith(expected) and 'application-debuggable' not in badging,
            'Package, code, version name or release type mismatch.')
    tool('zipalign', '-c', '4', apk)


def contents(apk):
    with zipfile.ZipFile(apk) as z:
        files = z.infolist()
        require(len(files) == len(set(z.namelist())), 'Duplicate APK entry.')
        require(sum(f.file_size for f in files) <= LIMIT, 'Unexpected APK contents size.')
        require('AndroidManifest.xml' in z.namelist() and 'classes.dex' in z.namelist(),
                'Not an Android application.')
        return [(f.filename, f.compress_type, digest(z.read(f))) for f in files]


def verify_signed(unsigned, signed, tag):
    verify_identity(signed, tag)
    result = tool('apksigner', 'verify', '--verbose', '--print-certs', signed)
    certs = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)', result, re.M)
    require([v.lower() for v in certs] == [CERT], 'Unexpected signing certificate.')
    require(contents(unsigned) == contents(signed), 'APK payload differs from Android CI.')


def validate_run(run, commit, tag):
    require(run['event'] == 'push' and run['status'] == 'completed' and run['conclusion'] == 'success'
            and run['head_sha'] == commit and run['head_branch'] == tag and run['path'] == CI
            and run['repository']['full_name'] == REPO and run['head_repository']['full_name'] == REPO,
            'Not a successful tag build in the official repository.')


def candidate(run_id, commit, tag, directory):
    run = api(f'actions/runs/{run_id}')
    validate_run(run, commit, tag)
    name = f"unsigned-{tag}-{run['run_attempt']}"
    matching = [a for a in api(f'actions/runs/{run_id}/artifacts')['artifacts'] if a['name'] == name]
    require(len(matching) == 1 and not matching[0]['expired'], 'Missing/expired CI artifact. Rerun tag CI.')
    item = matching[0]
    require(item['size_in_bytes'] < LIMIT, 'Unexpected artifact size.')
    raw = binary(f"actions/artifacts/{item['id']}/zip")
    require(item['digest'] == 'sha256:' + digest(raw), 'CI artifact checksum mismatch.')
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        require(z.namelist() == [UNSIGNED] and z.getinfo(UNSIGNED).file_size < LIMIT, 'Unexpected archive.')
        apk = directory / UNSIGNED
        apk.write_bytes(z.read(UNSIGNED))
    verify_identity(apk, tag)
    return apk


def remote_check(tag, commit):
    ref = api(f'git/ref/tags/{tag}')['object']
    if ref['type'] == 'tag':  # Peel the annotated tag, never a branch of the same name.
        ref = api(f"git/tags/{ref['sha']}")['object']
    require(ref['type'] == 'commit' and ref['sha'] == commit, 'Remote tag changed.')
    require(version(tag) > version(api('releases/latest')['tag_name']),
            'Never replace or downgrade a published version.')


def local_check(tag):
    require(not os.environ.get('GITHUB_ACTIONS'), 'Signing is local only.')
    commit = check_tag(tag)
    require(json.loads(gh('api', 'user'))['login'] == 'lizubian', 'Check GitHub account.')
    require(git('rev-parse', 'HEAD') == commit and not git('status', '--porcelain', '--untracked-files=no'),
            'Use a clean checkout at the reviewed release commit.')
    remote_check(tag, commit)
    return commit


def download(tag, directory):
    commit = local_check(tag)
    runs = api(f'actions/workflows/android.yml/runs?event=push&head_sha={commit}&per_page=100')
    runs = [r for r in runs['workflow_runs'] if r['head_branch'] == tag]
    require(runs, 'No tag build found. Push the tag and wait for Android CI.')
    run_id = max(r['id'] for r in runs)
    unsigned = candidate(run_id, commit, tag, directory)
    (directory / 'run-id').write_text(str(run_id), encoding='ascii')
    print(f'Android CI run {run_id}, commit {commit}, unsigned SHA-256 {file_hash(unsigned)}')


def upload(release, path):
    """Allow retry only when every already-uploaded byte matches."""
    checksum = 'sha256:' + file_hash(path)
    if not any(a['name'] == path.name for a in release['assets']):
        gh('release', 'upload', release['tag_name'], str(path), '--repo', REPO)
    updated = api(f"releases/{release['id']}")
    require(updated['draft'] and updated['tag_name'] == release['tag_name']
            and any(a['name'] == path.name and a['state'] == 'uploaded' and a['digest'] == checksum
                    for a in updated['assets']), 'Draft changed or existing asset digest mismatch.')
    return updated


def submit(tag, directory):
    commit = local_check(tag)
    run_id = int((directory / 'run-id').read_text(encoding='ascii'))
    signed = directory / f'ZaoTing-{tag[1:]}.apk'
    verify_signed(directory / UNSIGNED, signed, tag)
    title = f'噪停记录 {tag}'
    matches = [r for r in api('releases?per_page=100') if r['tag_name'] == tag]
    if matches:
        require(len(matches) == 1 and matches[0]['draft'] and matches[0]['name'] == title,
                'Existing release cannot be replaced.')
        draft = matches[0]
    else:
        draft = api('releases', 'POST', {'tag_name': tag, 'target_commitish': commit,
                                        'name': title, 'draft': True, 'prerelease': False})
    draft = upload(draft, signed)
    gh('workflow', 'run', 'publish.yml', '--repo', REPO, '--ref', 'main',
       '-f', f'tag={tag}', '-f', f'run_id={run_id}', '-f', f"draft_id={draft['id']}",
       '-f', 'apk_sha256=' + file_hash(signed))
    print(f'Private draft submitted. Check https://github.com/{REPO}/actions/workflows/publish.yml')


def publish(tag, run_id, draft_id, expected, directory):
    require(os.environ.get('GITHUB_REF') == 'refs/heads/main'
            and os.environ.get('GITHUB_REPOSITORY') == REPO
            and os.environ.get('GITHUB_EVENT_NAME') == 'workflow_dispatch',
            'Publication is restricted to the main workflow.')
    require(re.fullmatch(r'[0-9a-f]{64}', expected), 'Invalid signed digest.')
    commit = check_tag(tag)
    remote_check(tag, commit)
    unsigned = candidate(run_id, commit, tag, directory)
    release = api(f'releases/{draft_id}')
    require(release['tag_name'] == tag and release['draft'] and not release['prerelease'],
            'Wrong release draft.')
    base = f'ZaoTing-{tag[1:]}'
    signed = directory / (base + '.apk')
    assets = [a for a in release['assets'] if a['name'] == signed.name]
    require(len(assets) == 1 and assets[0]['size'] < LIMIT and assets[0]['state'] == 'uploaded'
            and assets[0]['digest'] == 'sha256:' + expected, 'Unexpected signed asset.')
    signed.write_bytes(binary(f"releases/assets/{assets[0]['id']}"))
    require(file_hash(signed) == expected, 'Signed file changed in transit.')
    verify_signed(unsigned, signed, tag)
    source = directory / (base + '-source.zip')
    sums = directory / 'SHA256SUMS.txt'
    git('archive', '--format=zip', f'--output={source}', commit)
    sums.write_bytes(''.join(f'{file_hash(p)}  {p.name}\n' for p in [signed, source]).encode())
    release = upload(upload(release, source), sums)
    expected_assets = {p.name: 'sha256:' + file_hash(p) for p in [signed, source, sums]}
    require(len(release['assets']) == 3 and {a['name']: a['digest'] for a in release['assets']} == expected_assets,
            'Unverified assets found in the draft.')
    remote_check(tag, commit)
    url = f'https://github.com/{REPO}'
    files = f'{url}/releases/download/{tag}'
    notes = (f'**[下载 {signed.name}]({files}/{signed.name})** · Android 10 及以上 · 免费开源\n\n'
             '请先备份重要档案，使用本仓库正式版的用户可以直接覆盖升级。\n\n'
             f'[源码]({files}/{source.name}) · [SHA-256]({files}/{sums.name}) · '
             f'[构建记录]({url}/actions/runs/{run_id}) · [使用说明]({url}/blob/{tag}/README.md)\n\n'
             f'签名证书 SHA-256 \x60{CERT}\x60')
    final = api(f'releases/{draft_id}', 'PATCH', {'draft': False, 'prerelease': False, 'make_latest': 'true',
                                                 'name': f'噪停记录 {tag}', 'body': notes})
    require(not final['draft'] and final['tag_name'] == tag, 'Publication failed.')
    print(final['html_url'])


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest='mode', required=True)
    for name in ('check-tag', 'download', 'submit', 'publish'):
        command = commands.add_parser(name)
        command.add_argument('tag')
        if name in ('download', 'submit'):
            command.add_argument('directory', type=Path)
        if name == 'publish':
            command.add_argument('run_id', type=int)
            command.add_argument('draft_id', type=int)
            command.add_argument('apk_sha256')
    args = parser.parse_args()
    if args.mode == 'check-tag':
        require(check_tag(args.tag) == git('rev-parse', 'HEAD'), 'Mismatched checkout.')
    elif args.mode == 'download':
        download(args.tag, args.directory.resolve())
    elif args.mode == 'submit':
        submit(args.tag, args.directory.resolve())
    else:
        with tempfile.TemporaryDirectory() as d:
            publish(args.tag, args.run_id, args.draft_id, args.apk_sha256, Path(d))


if __name__ == '__main__':
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        sys.exit(f'Release stopped: {error}')
