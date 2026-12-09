import unittest
from unittest.mock import patch
import local_db


class LocalDbTest(unittest.TestCase):
    def test_remote_endpoint_is_rejected(self):
        self.assertFalse(local_db.is_local_endpoint('tcp://example.com:2375'))
        self.assertTrue(local_db.is_local_endpoint('npipe:////./pipe/docker_engine'))
        self.assertTrue(local_db.is_local_endpoint('unix:///var/run/docker.sock'))

    def test_wrong_volume_labels_are_rejected(self):
        self.assertFalse(local_db.valid_volume({'Name': local_db.VOLUME, 'Labels': {}}))
        self.assertTrue(local_db.valid_volume({'Name': local_db.VOLUME, 'Driver': 'local', 'Labels': {
            'com.docker.compose.project': 'my-cheongyak',
            'com.docker.compose.volume': 'local-db'}}))

    def test_refuses_when_any_container_uses_volume(self):
        with patch('local_db.docker', side_effect=['container-id']):
            with self.assertRaisesRegex(ValueError, '컨테이너'):
                local_db.check_unused('desktop-linux')


if __name__ == '__main__':
    unittest.main()
