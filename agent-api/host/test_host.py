"""Standard-library isolation and protocol checks; no original game is needed."""
import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import launcher

class HostTests(unittest.TestCase):
    def fake_game(self,root):
        game=root/"game";game.mkdir();(game/"game-lib.jar").write_bytes(b"synthetic")
        for name in launcher.RUNTIME_DIRECTORIES:
            (game/name).mkdir();(game/name/"program-dependency").write_text("synthetic",encoding="utf-8")
        return game
    def test_only_runtime_allowlist_copied(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);game=self.fake_game(root)
            for name in ("replays","saves","mods","cache"):(game/name).mkdir();(game/name/"private-marker").write_text("synthetic")
            (game/"preferences.ini").write_text("synthetic-private-setting")
            run=launcher.isolate(game,root/"new-run")
            self.assertEqual({p.name for p in run.iterdir()},{"game-lib.jar",*launcher.RUNTIME_DIRECTORIES})
    def test_existing_work_rejected(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);game=self.fake_game(root);work=root/"exists";work.mkdir()
            with self.assertRaisesRegex(ValueError,"must_not_exist"):launcher.isolate(game,work)
    def test_work_inside_game_rejected(self):
        with tempfile.TemporaryDirectory() as t:
            game=self.fake_game(Path(t))
            with self.assertRaisesRegex(ValueError,"outside_game_root"):launcher.isolate(game,game/"new")
    def test_wrong_jar_fails_closed(self):
        with tempfile.TemporaryDirectory() as t:
            game=self.fake_game(Path(t))
            with self.assertRaisesRegex(ValueError,"unsupported_game_jar"):launcher.checked_game(game)
    def test_sources_are_explicit_and_probe_free(self):
        sources={p.stem for p in (launcher.HERE/"src").glob("*.java")}
        self.assertEqual(sources,set(launcher.SOURCES));self.assertFalse(any("Probe" in s for s in sources))
    def test_public_parent_schemas_selected(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);host=root/"host";host.mkdir()
            for v in ("0.1.0","0.2.0"):(root/f"agent-api-{v}.json").write_text("{}")
            with patch.object(launcher,"HERE",host):self.assertEqual(launcher.schema_directory(),root)
    def test_protocol_normalization(self):
        with tempfile.TemporaryDirectory() as t:
            src=launcher.HERE/"src"
            files=[src/(name+".java") for name in ("NativeAgentJson","NativeAgentProtocol","NativeAgentApi")]
            subprocess.run(["javac","-encoding","UTF-8","-d",t,*map(str,files),str(launcher.HERE/"tests/ProtocolSelfTest.java")],check=True,capture_output=True)
            result=subprocess.run(["java","-cp",t,"ProtocolSelfTest"],check=True,capture_output=True,text=True)
            self.assertIn("checks=8",result.stdout)

if __name__=="__main__":unittest.main()
