"""Run with: python -B -m unittest discover -s scripts -p 'test_setup_ide.py'."""
import importlib.util
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location("setup_ide", Path(__file__).with_name("setup-ide.py"))
ide = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ide)

ORIGINAL = br'<application><component name="Other"><option name="x" value="1"/></component><component name="TodoConfiguration"><pattern pattern="\btodo\b.*"/><filter name="personal"><pattern index="0"/></filter></component></application>'


class SetupTest(unittest.TestCase):
    def test_merge_preserves_and_repeats(self):
        data, changes = ide.merge(ORIGINAL)
        self.assertEqual(len(changes), 6)
        root = ET.fromstring(data)
        self.assertEqual(root.find("./component[@name='Other']/option").get("value"), "1")
        todo = root.find("./component[@name='TodoConfiguration']")
        patterns = todo.findall("pattern")
        self.assertEqual(patterns[0].get("pattern"), r"\btodo\b.*")
        self.assertEqual(todo.find("./filter[@name='personal']/pattern").get("index"), "0")
        for name, regex in ide.FILTERS.items():
            index = int(todo.find(f"./filter[@name='{name}']/pattern").get("index"))
            self.assertEqual(patterns[index].get("pattern"), regex)
        self.assertEqual(ide.merge(data), (data, []))

    def test_matching(self):
        for name in ide.NAMES:
            regex = ide.FILTERS[f"마이청약: {name}"]
            self.assertTrue(re.search(regex, f"// TODO({name}, #61): 작업"))
            self.assertFalse(re.search(regex, f"// TODO: {name} 확인"))
            self.assertFalse(re.search(regex, f"// TODO({name}님, #61): 작업"))
        self.assertTrue(re.search(ide.FILTERS["마이청약: 미배정"], "// TODO: 작업"))
        self.assertFalse(re.search(ide.FILTERS["마이청약: 미배정"], "// TODO(김한욱, #61): 작업"))

    def test_defaults(self):
        data, _ = ide.merge(None)
        todo = ET.fromstring(data).find("./component[@name='TodoConfiguration']")
        self.assertEqual([p.get("pattern") for p in todo.findall("pattern")[:2]],
                         [r"\btodo\b.*", r"\bfixme\b.*"])

    def test_conflict(self):
        root = ET.fromstring(ORIGINAL)
        root.find(".//filter").set("name", "마이청약: 김한욱")
        with self.assertRaises(ValueError):
            ide.merge(ET.tostring(root))

    def test_dry_run_backup_and_repeat(self):
        with tempfile.TemporaryDirectory() as tmp:
            config = Path(tmp)
            options = config / "options"
            options.mkdir()
            path = options / "editor.xml"
            path.write_bytes(ORIGINAL)
            ide.install(config)
            self.assertEqual(path.read_bytes(), ORIGINAL)
            self.assertEqual(list(options.glob("*.bak")), [])
            with patch.object(ide, "ensure_ide_closed"):
                ide.install(config, True)
                updated = path.read_bytes()
                ide.install(config, True)
            self.assertEqual(path.read_bytes(), updated)
            backups = list(options.glob("*.bak"))
            self.assertEqual(len(backups), 1)
            self.assertEqual(backups[0].read_bytes(), ORIGINAL)

    def test_windows_mcp_proxy_detection(self):
        exe = r"C:\Users\test\IntelliJ IDEA\bin\idea64.exe"
        self.assertFalse(ide.is_windows_ide_process(
            {"Name": "idea64.exe", "CommandLine": f'"{exe}" stdioMcpServer'}))
        self.assertTrue(ide.is_windows_ide_process(
            {"Name": "idea64.exe", "CommandLine": f'"{exe}" project'}))
        self.assertTrue(ide.is_windows_ide_process(
            {"Name": "idea64.exe", "CommandLine": f'"{exe}" stdioMcpServer extra'}))
        self.assertTrue(ide.is_windows_ide_process(
            {"Name": "idea64.exe", "CommandLine": None}))
        self.assertFalse(ide.is_windows_ide_process(
            {"Name": "python.exe", "CommandLine": None}))

    def test_running_ide_blocks_write(self):
        with tempfile.TemporaryDirectory() as tmp:
            config = Path(tmp)
            (config / "options").mkdir()
            path = config / "options" / "editor.xml"
            path.write_bytes(ORIGINAL)
            with patch.object(ide, "ensure_ide_closed", side_effect=ValueError("running")):
                with self.assertRaises(ValueError):
                    ide.install(config, True)
            self.assertEqual(path.read_bytes(), ORIGINAL)
            self.assertEqual(list(path.parent.glob("*.bak")), [])


if __name__ == "__main__":
    unittest.main()
