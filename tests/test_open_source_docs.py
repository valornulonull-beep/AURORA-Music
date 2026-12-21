"""Verificações locais dos documentos de código aberto."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets/opensource"


class OpenSourceDocsTests(unittest.TestCase):
    def test_bundled_documents_match_project(self):
        for name in ("LICENSE", "LICENSE_NOTICE.md", "THIRD_PARTY_NOTICES.md"):
            self.assertEqual((ROOT / name).read_bytes(), (ASSETS / name).read_bytes())
        for file in (ROOT / "licenses").glob("*.txt"):
            self.assertEqual(file.read_bytes(), (ASSETS / "licenses" / file.name).read_bytes())

    def test_source_link_matches_version(self):
        gradle = (ROOT / "app/build.gradle.kts").read_text()
        dialog = (ROOT / "app/src/main/java/com/aurora/music/OpenSourceDialog.kt").read_text()
        self.assertIn('versionName = "0.6.7-beta"', gradle)
        self.assertIn("/archive/refs/heads/beta/0.6.7-spotify-import-fix.zip", dialog)


if __name__ == "__main__":
    unittest.main()
