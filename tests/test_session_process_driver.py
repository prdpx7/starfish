"""Host protocol checks, not Android execution/persistence evidence."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("session_process_driver", Path(__file__).resolve().parents[1] / "scripts/session-process-integration.py")
driver = importlib.util.module_from_spec(spec)
spec.loader.exec_module(driver)


class ProtocolTest(unittest.TestCase):
    fixture_run = "01234567-89ab-4cde-8123-456789abcdef"
    uid = 10123

    def marker(self, **changes):
        fields = dict(starfish_checkpoint="saved", fixture_run=self.fixture_run, fixture_uid=str(self.uid),
                      fixture_pid="5432", envelope_sha256="abc123ef" * 8)
        fields.update(changes)
        return "\n".join(f"INSTRUMENTATION_STATUS: {key}={value}" for key, value in fields.items())

    def test_reads_actual_instrumentation_fields_including_digest_digits(self):
        proof = driver.parse_checkpoint(self.marker(), "saved", self.fixture_run, self.uid)
        self.assertEqual((5432, self.uid, "abc123ef" * 8), (proof["pid"], proof["uid"], proof["envelopeSha256"]))

    def test_rejects_old_run_wrong_stage_or_foreign_uid(self):
        for changes in [dict(fixture_run="old"), dict(starfish_checkpoint="removed"), dict(fixture_uid="10080")]:
            with self.subTest(changes=changes), self.assertRaises(RuntimeError):
                driver.parse_checkpoint(self.marker(**changes), "saved", self.fixture_run, self.uid)

    def test_rejects_missing_malformed_or_system_process_identity(self):
        for changes in [dict(fixture_pid=""), dict(fixture_pid="-1"), dict(fixture_uid="unknown"), dict(envelope_sha256="short")]:
            with self.subTest(changes=changes), self.assertRaises(RuntimeError):
                driver.parse_checkpoint(self.marker(**changes), "saved", self.fixture_run, self.uid)
        with self.assertRaises(RuntimeError):
            driver.parse_checkpoint(self.marker(fixture_uid="2000"), "saved", self.fixture_run, 2000)
        with self.assertRaises(RuntimeError):
            driver.parse_checkpoint("OK (1 test)", "saved", self.fixture_run, self.uid)

    def test_junit_ok_text_or_zero_exit_without_a_pass_is_insufficient(self):
        for text in ["OK (1 test)", "INSTRUMENTATION_STATUS_CODE: -3\nOK (1 test)",
                     "INSTRUMENTATION_STATUS_CODE: -4\nOK (1 test)",
                     "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_STATUS_CODE: -2\nOK (1 test)",
                     "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)"]:
            with self.subTest(text=text), self.assertRaises(RuntimeError):
                driver.require_test_pass(text, 0)

    def test_accepts_one_success_but_rejects_its_transport_failure(self):
        text = "INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS_CODE: 2\nINSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        driver.require_test_pass(text, 0)
        with self.assertRaises(RuntimeError):
            driver.require_test_pass(text, 1)


if __name__ == "__main__":
    unittest.main()
