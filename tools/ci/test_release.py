"""Pure mocked release checks: no credentials, network, Cloud Build or Android builds."""
import unittest
from unittest.mock import patch

import release


PROJECT = 'kardo-test-project'
REGION = 'asia-south1'
BUILD_ID = '11111111-2222-4333-8444-555555555555'
BUILD_URL = f'https://cloudbuild.googleapis.com/v1/projects/{PROJECT}/locations/{REGION}/builds/{BUILD_ID}'


class Clock:
    def __init__(self):
        self.now = 0
        self.sleeps = []

    def monotonic(self):
        return self.now

    def sleep(self, seconds):
        self.sleeps.append(seconds)
        self.now += seconds


class BuildPollingTest(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.tokens = patch.object(release, 'cloud_token', return_value='mock-token')
        self.monotonic = patch.object(release.time, 'monotonic', side_effect=self.clock.monotonic)
        self.sleep = patch.object(release.time, 'sleep', side_effect=self.clock.sleep)
        for item in (self.tokens, self.monotonic, self.sleep):
            item.start()
            self.addCleanup(item.stop)

    def test_queued_working_success_polls_exact_regional_build(self):
        with patch.object(release, 'api', side_effect=[
            {'status': 'QUEUED'}, {'status': 'WORKING'}, {'status': 'SUCCESS', 'id': BUILD_ID},
        ]) as api:
            result = release.wait_for_build(PROJECT, REGION, BUILD_ID)
        self.assertEqual(result['status'], 'SUCCESS')
        self.assertEqual(self.clock.sleeps, [20, 20])
        self.assertEqual(api.call_count, 3)
        for call in api.call_args_list:
            self.assertEqual(call.args[:2], ('GET', BUILD_URL))
            self.assertEqual(call.kwargs['timeout'], 300)

    def test_pending_is_not_a_terminal_success(self):
        with patch.object(release, 'api', side_effect=[{'status': 'PENDING'}, {'status': 'SUCCESS'}]) as api:
            release.wait_for_build(PROJECT, REGION, BUILD_ID)
        self.assertEqual(api.call_count, 2)
        self.assertEqual(self.clock.sleeps, [20])

    def test_every_terminal_failure_is_rejected_and_cancelled_best_effort(self):
        for status in ('FAILURE', 'INTERNAL_ERROR', 'TIMEOUT', 'CANCELLED', 'EXPIRED'):
            with self.subTest(status=status), patch.object(release, 'api', side_effect=[{'status': status}, {}]) as api:
                with self.assertRaisesRegex(RuntimeError, 'Cloud build failed: ' + status):
                    release.wait_for_build(PROJECT, REGION, BUILD_ID)
                self.assertEqual(api.call_args_list[-1].args[:2], ('POST', BUILD_URL + ':cancel'))

    def test_missing_and_unknown_status_fail_closed(self):
        for response in ({}, {'status': 'STATUS_UNKNOWN'}, {'status': 'NEW_STATUS'}):
            with self.subTest(response=response), patch.object(release, 'api', side_effect=[response, {}]):
                with self.assertRaisesRegex(RuntimeError, 'unexpected status'):
                    release.wait_for_build(PROJECT, REGION, BUILD_ID)

    def test_timeout_stays_bounded_and_cancellation_error_cannot_replace_it(self):
        def api(method, url, *args, **kwargs):
            if method == 'POST':
                raise RuntimeError('cleanup failed')
            return {'status': 'QUEUED'}
        with patch.object(release, 'api', side_effect=api):
            with self.assertRaisesRegex(TimeoutError, '45 minutes'):
                release.wait_for_build(PROJECT, REGION, BUILD_ID)
        self.assertEqual(self.clock.now, 2700)
        self.assertTrue(all(0 < value <= 20 for value in self.clock.sleeps))

    def test_polling_error_survives_cancellation_error(self):
        original = SystemExit('original polling failure')
        with patch.object(release, 'api', side_effect=[original, RuntimeError('cleanup failed')]):
            with self.assertRaises(SystemExit) as caught:
                release.wait_for_build(PROJECT, REGION, BUILD_ID)
        self.assertIs(caught.exception, original)

    def test_missing_malformed_or_path_build_ids_never_make_requests(self):
        with patch.object(release, 'api') as api:
            for invalid in (None, '', 'arbitrary-id', '../other-build', BUILD_ID + '/operations/other', 123):
                with self.subTest(build_id=invalid), self.assertRaisesRegex(SystemExit, 'valid build identity'):
                    release.wait_for_build(PROJECT, REGION, invalid)
            api.assert_not_called()

    def test_slow_request_cannot_turn_an_expired_wait_into_success(self):
        def api(method, *args, **kwargs):
            if method == 'GET':
                self.clock.now = 2701
                return {'status': 'SUCCESS'}
            return {}
        with patch.object(release, 'api', side_effect=api):
            with self.assertRaises(TimeoutError):
                release.wait_for_build(PROJECT, REGION, BUILD_ID)


if __name__ == '__main__':
    unittest.main()
