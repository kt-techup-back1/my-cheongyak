import unittest
from unittest.mock import patch

import dev_doctor


class DoctorTest(unittest.TestCase):
    def test_java_21_is_accepted(self):
        self.assertTrue(dev_doctor.is_java_21('openjdk version "21.0.2"'))
        self.assertFalse(dev_doctor.is_java_21('openjdk version "17.0.2"'))

    def test_failed_commands_do_not_expose_output(self):
        with patch('dev_doctor.subprocess.run', side_effect=FileNotFoundError):
            self.assertIsNone(dev_doctor.run(['missing']))

    def test_invalid_health_output_is_not_ready(self):
        self.assertFalse(dev_doctor.is_healthy('starting'))
        self.assertTrue(dev_doctor.is_healthy('healthy'))


if __name__ == '__main__':
    unittest.main()
