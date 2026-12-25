"""Local unit and integration checks. No Paper download, player, EULA or stored round needed."""
import contextlib
import csv
import hashlib
import io
import json
from pathlib import Path
import shutil
import socket
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
import zipfile

import duel
from contact import along, closing, Contact, exchange
import pressure


class Install(unittest.TestCase):
    def test_files(self):
        for name, sha in duel.JARS.items():
            path = duel.HERE / "plugins" / name
            if not path.exists() and name == duel.TF:
                path = duel.HERE.parent.parent / "releases" / name
            duel.check(path, sha)
            with zipfile.ZipFile(path) as jar:
                self.assertIsNone(jar.testzip())
                if name != duel.TF:
                    for resource in ("plugin.yml", "wild-ground.dat.gz", "nature.dat.gz"):
                        self.assertEqual(jar.read(resource), (duel.HERE / "guardlab" / resource).read_bytes())

    def test_setup(self):
        with TemporaryDirectory() as temp, contextlib.redirect_stdout(io.StringIO()):
            root = Path(temp) / "대련 서버"
            paper = Path(temp) / "local.jar"
            paper.write_bytes(b"test fixture")
            with self.assertRaises(ValueError):
                duel.setup(root, paper)
            self.assertFalse(root.exists())
            with patch.object(duel, "PAPER_SHA", hashlib.sha256(paper.read_bytes()).hexdigest()):
                duel.setup(root, paper)
                self.assertEqual(duel.validate(root), {"port": 25565, "offline": False})
                self.assertIn("eula=false", (root / "eula.txt").read_text())
                with patch.object(sys, "stdin", io.StringIO()):
                    with self.assertRaises(ValueError):
                        duel.consent(root)
                self.assertNotIn("eula=true", (root / "eula.txt").read_text())
                self.assertTrue((root / "plugins/GuardLab/arena.new").exists())
                self.assertTrue((root / "plugins/GuardLab/wild.enabled").exists())
                self.assertFalse((root / "ops.json").exists())
                self.assertFalse((root / "practice").exists())
                with self.assertRaises(ValueError):
                    duel.setup(root, paper)
                props = root / "server.properties"
                original = props.read_text()
                for bad in ("server-ip=0.0.0.0", "enable-rcon=true", "online-mode=false",
                            r"server\u002dip=0.0.0.0", "foo=bar\\", "other=x\rserver-ip=*"):
                    with self.subTest(bad=bad):
                        props.write_text(original + bad + "\n")
                        with self.assertRaises(ValueError):
                            duel.validate(root)
                props.write_text(original.replace("server-ip=127.0.0.1", "server-ip="))
                with self.assertRaises(ValueError):
                    duel.validate(root)
                props.write_text(original)
                (root / "plugins/GuardLab.jar").write_bytes(b"broken")
                with self.assertRaises(ValueError):
                    duel.validate(root)
                private = Path(temp) / "offline"
                duel.setup(private, paper, 25567, True)
                self.assertEqual(duel.validate(private), {"port": 25567, "offline": True})
                self.assertIn("server-ip=127.0.0.1", (private / "server.properties").read_text())


class Update(unittest.TestCase):
    """A made-up server folder and made-up TrailFang files. Nothing is downloaded."""

    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.home = Path(self.temp.name) / "서버"
        self.plugins = self.home / "plugins"
        (self.plugins / "TrailFang").mkdir(parents=True)
        (self.plugins / "TrailFang/config.yml").write_text("mine: 1\n")
        self.old = self.jar(self.plugins / "TrailFang-1.0.0.jar", "1.0.0")
        self.write({"port": 25599, "offline": True})
        out = contextlib.redirect_stdout(io.StringIO())
        out.__enter__()
        self.addCleanup(out.__exit__, None, None, None)

    def write(self, info):
        (self.home / duel.MARK).write_text(json.dumps(info))

    @staticmethod
    def jar(path, version, name="TrailFang"):
        with zipfile.ZipFile(path, "w") as jar:
            jar.writestr("paper-plugin.yml", f"name: {name}\nversion: '{version}'\n")
        return hashlib.sha256(path.read_bytes()).hexdigest()

    def names(self):
        return sorted(p.name for p in self.plugins.glob("*.jar"))

    def test_there_and_back(self):
        new = Path(self.temp.name) / "TrailFang-1.1.0.jar"
        sha = self.jar(new, "1.1.0")
        duel.update(self.home, str(new))
        self.assertEqual(self.names(), ["TrailFang-1.1.0.jar"])
        info = duel.settings(self.home)
        self.assertEqual(info["trailfang"], {"name": "TrailFang-1.1.0.jar", "sha256": sha})
        duel.check_trailfang(self.home, duel.current(info))
        self.assertEqual((self.home / "backups/1.0.0/TrailFang/config.yml").read_text(), "mine: 1\n")
        duel.check(self.home / "backups/1.0.0/TrailFang-1.0.0.jar", self.old)
        (self.plugins / "TrailFang/config.yml").write_text("mine: 2\n")
        duel.update(self.home, str(new))
        self.assertFalse((self.home / "backups/1.1.0").exists())
        duel.rollback(self.home)
        self.assertEqual(self.names(), ["TrailFang-1.0.0.jar"])
        self.assertEqual((self.plugins / "TrailFang/config.yml").read_text(), "mine: 2\n")
        duel.rollback(self.home)
        self.assertEqual(self.names(), ["TrailFang-1.1.0.jar"])
        self.assertTrue((self.home / "backups/1.0.0-2/TrailFang-1.0.0.jar").is_file())

    def test_practice_plugin(self):
        kit = Path(self.temp.name) / "kit"
        (kit / "plugins").mkdir(parents=True)
        (kit / "plugins/GuardLab-9.0.0.jar").write_bytes(b"new")
        new = Path(self.temp.name) / "TrailFang-1.0.0.jar"
        shutil.copyfile(self.plugins / "TrailFang-1.0.0.jar", new)
        pins = {duel.TF: duel.JARS[duel.TF], "GuardLab-9.0.0.jar": hashlib.sha256(b"new").hexdigest()}
        with patch.object(duel, "HERE", kit), patch.object(duel, "JARS", pins):
            duel.update(self.home, str(new))
            self.assertFalse((self.plugins / "GuardLab.jar").exists())
            (self.plugins / "GuardLab.jar").write_bytes(b"old")
            duel.update(self.home, str(new))
            duel.update(self.home, str(new))
            self.assertEqual((self.plugins / "GuardLab.jar").read_bytes(), b"new")
            self.assertEqual([p.read_bytes() for p in (self.home / "backups").glob("GuardLab-*.jar")], [b"old"])
            (kit / "plugins/GuardLab-9.0.0.jar").write_bytes(b"broken")
            (self.plugins / "GuardLab.jar").write_bytes(b"old")
            with self.assertRaises(ValueError):
                duel.update(self.home, str(new))
            self.assertEqual((self.plugins / "GuardLab.jar").read_bytes(), b"old")

    def test_download(self):
        new = Path(self.temp.name) / "download.jar"
        sha = self.jar(new, "1.2.0")
        files = {"src/main/resources/paper-plugin.yml": b"name: TrailFang\nversion: '1.2.0'\n",
                 "releases/TrailFang-1.2.0.jar": new.read_bytes(),
                 "releases/TrailFang-1.2.0.jar.sha256": f"{sha}  TrailFang-1.2.0.jar\n".encode()}
        with patch.object(duel, "fetch", lambda name, limit: files[name]):
            duel.update(self.home, None)
            self.assertEqual(self.names(), ["TrailFang-1.2.0.jar"])
            duel.rollback(self.home)
            files["releases/TrailFang-1.2.0.jar.sha256"] = b"0" * 64
            with self.assertRaises(ValueError):
                duel.update(self.home, "1.2.0")
        self.assertEqual(self.names(), ["TrailFang-1.0.0.jar"])

    def test_refusals(self):
        other = Path(self.temp.name) / "Other.jar"
        self.jar(other, "9.0", "Other")
        for wanted in (str(other), "../3", "missing.jar"):
            with self.subTest(wanted=wanted), self.assertRaises(ValueError):
                duel.update(self.home, wanted)
        with self.assertRaises(ValueError):
            duel.rollback(self.home)
        new = Path(self.temp.name) / "TrailFang-1.1.0.jar"
        self.jar(new, "1.1.0")
        with socket.socket() as server:
            server.bind((duel.HOST, 0))
            server.listen()
            self.write({"port": server.getsockname()[1], "offline": True})
            with self.assertRaises(ValueError):
                duel.update(self.home, str(new))
        self.write({"port": 25599, "offline": True})
        with patch.object(duel, "mark", side_effect=OSError("disk full")), self.assertRaises(OSError):
            duel.update(self.home, str(new))
        self.assertEqual(self.names(), ["TrailFang-1.0.0.jar"])
        duel.check(self.plugins / "TrailFang-1.0.0.jar", self.old)
        self.jar(self.plugins / "TrailFang-0.9.0.jar", "0.9.0")
        with self.assertRaises(ValueError):
            duel.update(self.home, str(new))
        self.assertEqual(self.names(), ["TrailFang-0.9.0.jar", "TrailFang-1.0.0.jar"])


class Analysis(unittest.TestCase):
    def test_geometry(self):
        box = (-.3, 0, 2.7), (.3, .85, 3.3)
        self.assertTrue(along((0, .5, 0), (0, 0, 1), *box, 3))
        self.assertFalse(along((0, .5, 0), (0, 0, -1), *box, 3))
        self.assertFalse(along((0, .5, 0), (0, 0, 1), *box, 2.5))
        self.assertFalse(along((0, 1.6, 0), (0, 0, 1), *box, 3))
        self.assertEqual(closing(((0, 0, 0), (4, 0, 0)), ((0, 0, 1), (3, 0, 1)))[0],
                         round((1 + 10 ** .5 - 17 ** .5) / 2, 3))
        self.assertEqual(closing(((0, 0, 0), (4, 0, 0)), ((1, 0, 0), (5, 0, 0))), (1, -1))
        self.assertEqual(exchange([(10, "direct"), (80, "direct"), (81, "bite"),
                                   (84, "direct")]), ([10, 80], [84]))
        c = Contact()
        self.assertNotIn("aim", c.event(30, "direct"))
        self.assertEqual(len(pressure.sequence([(1, "direct"), (30, "direct")])), 1)

    def test_rush(self):
        stats = pressure.Rush()
        player = dict(x="0", y="0", z="0", yaw="0", pitch="0")
        wolf = dict(x="0", y="0", z="5", bodyWidth=".6", bodyHeight=".85")
        stats.sample(2, player, wolf, 0)
        stats.sample(12, player, dict(wolf, x="1.75"), 0)
        stats.sample(20, player, dict(wolf, x="-.75"), 1)
        stats.sample(24, player, dict(wolf, z="-.5"), 3)
        stats.sample(26, player, dict(wolf, z=".5"), 2)
        stats.sample(35, player, dict(wolf, x="7"), 0)
        self.assertEqual(stats.summary(), dict(span=2.5, locked=1, aim=0, measured=6))
        stats.sample(36, dict(player, yaw="90"), dict(wolf, x=".5", z="0"), 3)
        self.assertEqual(stats.summary()["locked"], 2)

    def test_aim_offsets(self):
        stats = pressure.Rush()
        player = dict(x="0", y="0", z="0", yaw="0", pitch="30")
        wolf = dict(x="0", y="0", z="2", bodyWidth=".6", bodyHeight=".85")
        for tick in range(6):
            stats.sample(tick, player, dict(wolf, x="0" if tick == 1 else "2"), 1)
        data = stats.summary([0, 4, 6])
        self.assertEqual(data["alignment"], dict(ticks=2, current=0, earlier3=1, earlier4=1))
        self.assertEqual(data["onDirect"], dict(ticks=1, current=0, earlier3=1, earlier4=0))
        stats.sample(7, player, wolf, 1)
        stats.sample(8, player, wolf, 1)
        self.assertEqual(stats.summary([8])["onDirect"]["ticks"], 0)
        for tick in range(9, 12):
            stats.sample(tick, player, wolf, 1)
        self.assertEqual(stats.summary([11])["onDirect"],
                         dict(ticks=1, current=1, earlier3=1, earlier4=1))

    def test_shake_intervals(self):
        s = pressure.Shake()
        w = dict(x=0, z=0, target="true", sitting="false", shaking="true")
        s.sample(1, w)
        s.sample(2, w)
        s.sample(3, dict(w, z=.25))
        s.sample(4, dict(w, target="false"))
        s.sample(5, dict(w, x=12))
        s.sample(6, dict(w, shaking=""))
        s.sample(7, dict(w, sitting="true"))
        s.sample(9, w)
        self.assertEqual(s.summary(), dict(ticks=5, intervals=2, moving=1, travel=.25, longest=1))

    def test_terminal_damage(self):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "round-1700000009000.csv"
            header = ("tick,event,actor,cause,damage\n1,sample,P,,\n"
                      "2,damage,P,ENTITY_ATTACK-RED,4\n")
            for hit, label in [("FALL-other", "낙하"), ("ENTITY_ATTACK-GREEN", "물기")]:
                path.write_text(header + f"9,damage,P,{hit},1\n9,end,P,패배,\n", encoding="utf8")
                data = pressure.analyse(path)
                self.assertEqual(data["finalDamage"]["tick"], 9)
                self.assertIn(label, pressure.show(data))
                self.assertNotIn("finalDamage", pressure.analyse(path, hi=5))
            path.write_text(header + "9,end,P,패배,\n", encoding="utf8")
            self.assertNotIn("finalDamage", pressure.analyse(path))
            path.write_text(header + "2,end,P,승리,\n", encoding="utf8")
            self.assertNotIn("finalDamage", pressure.analyse(path))

    def test_timeline(self):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "round-1700000006000.csv"
            keys = ("tick event actor mode version x y z yaw pitch bodyWidth bodyHeight hand "
                    "sneak los ground biteWait damage cause support").split()
            with path.open("w", encoding="utf8", newline="") as stream:
                writer = csv.DictWriter(stream, fieldnames=keys)
                writer.writeheader()
                for t in range(6):
                    writer.writerow(dict(tick=t, event="sample", actor="P", mode="DUEL", version="test",
                                         x=0, y=80, z=t/10, yaw=0, pitch=25, bodyWidth=.6,
                                         bodyHeight=1.8, hand="IRON_SWORD"))
                    writer.writerow(dict(tick=t, event="sample", actor="RED", x=0, y=80, z=3,
                                         bodyWidth=.6, bodyHeight=.85, los="true", ground="true",
                                         biteWait=0, support="GRASS_BLOCK"))
                for tick, actor, cause in [(6, "RED", "ENTITY_ATTACK-P"), (7, "BLUE", "ENTITY_SWEEP_ATTACK-P"),
                                           (8, "P", "THORNS-RED"), (42, "RED", "ENTITY_ATTACK-P"),
                                           (44, "P", "ENTITY_ATTACK-RED"), (47, "BLUE", "ENTITY_ATTACK-P")]:
                    writer.writerow(dict(tick=tick, event="damage", actor=actor, cause=cause, damage=1))
            with path.open("ab") as dst:
                dst.write(b"50,sample,P,\xec")
            result = pressure.analyse(path, detail=True, port=18777)
            red, blue = (result["wolves"][name] for name in ("RED", "BLUE"))
            self.assertEqual((red["direct"], red["bites"], red["thorns"]), (2, 1, 1))
            self.assertEqual(red["unanswered"], [6, 42])
            self.assertFalse(red["trailing"])
            self.assertEqual(blue["trailing"], [47])
            self.assertEqual((blue["sweeps"], blue["direct"]), (1, 1))
            self.assertIn("127.0.0.1:18777/?pov=1", red["link"])
            first, gap, reply = red["timeline"]
            self.assertEqual((first["aim"], first["player"], first["wolf"]), (True, .5, 0))
            self.assertNotIn("aim", gap)
            self.assertNotIn("wolf", reply)
            self.assertIn("직전 표본 없음", pressure.show(result))


if __name__ == "__main__":
    for check in ("check_report.py", "check_combos.py", "mesh_probe.py"):
        subprocess.run([sys.executable, "-B", duel.HERE / check], check=True)
    unittest.main()
