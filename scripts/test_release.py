import hashlib
import io
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import release as r


TAG = 'v1.2.1'
COMMIT = 'a' * 40
RUN = dict(event='push', status='completed', conclusion='success', head_sha=COMMIT,
           head_branch=TAG, path=r.CI, repository={'full_name': r.REPO},
           head_repository={'full_name': r.REPO}, run_attempt=1)


def pack(**entries):
    buf = io.BytesIO()
    with ZipFile(buf, 'w') as archive:
        for k, value in entries.items():
            archive.writestr(k, value)
    return buf.getvalue()


class Gates(unittest.TestCase):
    def test_stable_versions(self):
        self.assertLess(r.version('v1.9.99'), r.version('v1.10.0'))
        for tag in ['v1.2.03', 'v01.0.0', '1.2.1', 'v1.3.0-rc1', 'v1.1000.0',
                    'v2100.0.0', 'v1.2.1\n', 'v1.2.1/extra', 'v1.2.1; echo bad']:
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                r.version(tag)
        with self.assertRaises(ValueError):
            r.check_tag('v1.2.0')

    def test_remote_must_be_a_matching_new_tag(self):
        target = dict(type='commit', sha=COMMIT)
        tag = dict(type='tag', sha='b' * 40)
        latest = dict(tag_name='v1.2.0')
        with patch.object(r, 'api', side_effect=[{'object': tag}, {'object': target}, latest]):
            r.remote_check(TAG, COMMIT)
        with patch.object(r, 'api', side_effect=[{'object': target}, latest]):
            r.remote_check(TAG, COMMIT)
        with patch.object(r, 'api', side_effect=[{'object': target}]), self.assertRaises(ValueError):
            r.remote_check(TAG, 'd' * 40)
        with patch.object(r, 'api', side_effect=[{'object': target}, dict(tag_name=TAG)]), self.assertRaises(ValueError):
            r.remote_check(TAG, COMMIT)

    def test_wrong_run_is_rejected(self):
        r.validate_run(RUN, COMMIT, TAG)
        for key, value in [('event', 'pull_request'), ('status', 'in_progress'),
                           ('conclusion', 'failure'), ('head_sha', 'b' * 40), ('head_branch', 'main'),
                           ('path', 'unrelated.yml'), ('head_repository', {'full_name': 'other/fork'})]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                r.validate_run(dict(RUN, **{key: value}), COMMIT, TAG)

    def test_artifact_and_release_apis_need_different_media_types(self):
        with patch.object(r, 'gh') as gh:
            r.binary('actions/artifacts/9/zip')
            gh.assert_called_once_with('api', f'repos/{r.REPO}/actions/artifacts/9/zip')
            r.binary('releases/assets/20')
            gh.assert_called_with('api', f'repos/{r.REPO}/releases/assets/20',
                                  '-H', 'Accept: application/octet-stream')

    def test_archive_requires_exactly_one_verified_build(self):
        archive = pack(**{r.UNSIGNED: b'example'})
        asset = dict(name=f'unsigned-{TAG}-1', size_in_bytes=len(archive), expired=False,
                     id=3, digest='sha256:' + hashlib.sha256(archive).hexdigest())
        with TemporaryDirectory() as temp, patch.object(r, 'verify_identity'), \
                patch.object(r, 'binary', return_value=archive) as binary, \
                patch.object(r, 'api', side_effect=[RUN, {'artifacts': [asset]}] * 3):
            path = r.candidate(1, COMMIT, TAG, Path(temp))
            self.assertEqual(b'example', path.read_bytes())
            binary.return_value = pack(**{'../other': b'no'})
            with self.assertRaisesRegex(ValueError, 'checksum'):
                r.candidate(1, COMMIT, TAG, Path(temp))
            asset['digest'] = 'sha256:' + r.digest(binary.return_value)
            with self.assertRaisesRegex(ValueError, 'archive'):
                r.candidate(1, COMMIT, TAG, Path(temp))

    def test_certificate_and_payload_both_must_match(self):
        with TemporaryDirectory() as d, patch.object(r, 'verify_identity'), patch.object(r, 'tool') as tool:
            original, signed = Path(d) / 'original.apk', Path(d) / 'signed.apk'
            original.write_bytes(pack(**{'AndroidManifest.xml': b'abc', 'classes.dex': b'dex'}))
            signed.write_bytes(original.read_bytes())
            tool.return_value = 'Signer #1 certificate SHA-256 digest: ' + '0' * 64
            with self.assertRaisesRegex(ValueError, 'certificate'):
                r.verify_signed(original, signed, TAG)
            tool.return_value = 'Signer #1 certificate SHA-256 digest: ' + r.CERT
            r.verify_signed(original, signed, TAG)
            signed.write_bytes(pack(**{'AndroidManifest.xml': b'abc', 'classes.dex': b'changed'}))
            with self.assertRaisesRegex(ValueError, 'payload'):
                r.verify_signed(original, signed, TAG)

    def test_publish_cannot_run_from_pull_request(self):
        with patch.dict(os.environ, GITHUB_EVENT_NAME='pull_request', GITHUB_REPOSITORY=r.REPO,
                        GITHUB_REF='refs/heads/main'), self.assertRaisesRegex(ValueError, 'restricted'):
            r.publish(TAG, 1, 2, 'a' * 64, Path('.'))

    def test_wrong_version_and_debug_are_rejected(self):
        sample = "package: name='org.zaoting.recorder' versionCode='1002001' versionName='1.2.1'"
        with patch.object(r, 'tool') as tool:
            tool.return_value = sample
            r.verify_identity('file', TAG)
            for bad in [sample.replace('1002001', '3'), sample + '\napplication-debuggable',
                        sample.replace('recorder', 'other'), sample.replace('1.2.1', '1.2.2')]:
                tool.return_value = bad
                with self.assertRaises(ValueError):
                    r.verify_identity('file', TAG)


if __name__ == '__main__':
    unittest.main()
