#!/usr/bin/env python3
"""Offline unit tests for the HyperFonts M1 KernelSU module skeleton."""

from __future__ import annotations

import hashlib
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

MODULE_DIR = Path(__file__).resolve().parent
TEMPLATE_DIR = MODULE_DIR / "template"
PACK_SCRIPT = MODULE_DIR / "pack_module.py"
SHELL_SCRIPTS = (
    "customize.sh",
    "post-fs-data.sh",
    "service.sh",
    "uninstall.sh",
    "bin/hyperfonts-ctl",
)
REQUIRED_ZIP_FILES = frozenset(
    {"module.prop", *SHELL_SCRIPTS}
)


def find_sh() -> str:
    candidates = (
        r"C:\Program Files\Git\usr\bin\sh.exe",
        r"C:\Program Files\Git\bin\sh.exe",
        shutil.which("sh"),
    )
    for candidate in candidates:
        if candidate and Path(candidate).is_file():
            return str(candidate)
    raise RuntimeError("POSIX sh not found (need Git Bash or /bin/sh)")


SH = find_sh()


def to_msys(path: Path) -> str:
    """Convert a Windows path to a Git Bash POSIX path (no-op on POSIX hosts)."""
    raw = str(path.resolve()).replace("\\", "/")
    match = re.match(r"^([A-Za-z]):/", raw)
    if match:
        return "/" + match.group(1).lower() + raw[2:]
    return raw


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def make_ttf() -> bytes:
    """Construct a minimal well-formed SFNT offset table with 0 tables."""
    return struct.pack(">IHHHH", 0x00010000, 0, 0, 0, 0) + b"\x00" * 52


class ModuleFixture(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory(prefix="hyperfonts-m1-")
        self.base = Path(self.tmp.name)
        self.sysroot = self.base / "sysroot"
        self.mod_dir = self.base / "mod"
        self.state_dir = self.base / "state"
        self.mounts_file = self.base / "mounts"
        self.ctl_path = self.mod_dir / "bin" / "hyperfonts-ctl"

        # Build a fake Android root. Create partition symlinks BEFORE any
        # directory at the same path exists: Git Bash 'ln -s' otherwise places
        # the link inside the pre-existing directory.
        (self.sysroot / "system").mkdir(parents=True)
        (self.sysroot / "system" / "fonts").mkdir()
        (self.sysroot / "product" / "fonts").mkdir(parents=True)
        (self.sysroot / "system_ext" / "etc").mkdir(parents=True)
        (self.sysroot / "data" / "system" / "theme" / "fonts").mkdir(parents=True)
        os.symlink("../product", self.sysroot / "system" / "product", target_is_directory=True)
        os.symlink("../system_ext", self.sysroot / "system" / "system_ext", target_is_directory=True)

        shutil.copytree(TEMPLATE_DIR, self.mod_dir)
        for rel in SHELL_SCRIPTS:
            (self.mod_dir / rel).chmod(0o755)
        self.mounts_file.write_text(
            "tmpfs /product overlay ro 0 0\n"
            "KSU /data/adb/modules/hyperfonts overlay ro 0 0\n",
            encoding="utf-8",
        )

        self.env = os.environ.copy()
        self.env["HYPERFONTS_MOD_DIR"] = to_msys(self.mod_dir)
        self.env["HYPERFONTS_STATE_DIR"] = to_msys(self.state_dir)
        self.env["HYPERFONTS_SYS_ROOT"] = to_msys(self.sysroot)
        self.env["HYPERFONTS_MOUNTS_FILE"] = to_msys(self.mounts_file)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def run_sh(self, script: Path, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
        cmd = [SH, to_msys(script), *args]
        proc = subprocess.run(
            cmd, env=self.env, capture_output=True, text=True, encoding="utf-8", errors="replace"
        )
        if check and proc.returncode != 0:
            self.fail(f"command failed ({proc.returncode}): {cmd}\nstdout={proc.stdout}\nstderr={proc.stderr}")
        return proc

    def ctl(self, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
        return self.run_sh(self.ctl_path, *args, check=check)

    def post_fs_data(self) -> subprocess.CompletedProcess[str]:
        return self.run_sh(self.mod_dir / "post-fs-data.sh")

    def status(self) -> dict[str, str]:
        proc = self.ctl("status")
        result = {}
        for line in proc.stdout.splitlines():
            if "=" in line:
                key, value = line.split("=", 1)
                result[key] = value
        return result

    def manifest(self, release_id: str, stage: str = "releases") -> list[tuple[str, str, int, str]]:
        path = self.state_dir / stage / release_id / "manifest.tsv"
        rows = []
        for line in path.read_text(encoding="utf-8").splitlines():
            if not line:
                continue
            rel, digest, size, kind = line.split("\t")
            rows.append((rel, digest, int(size), kind))
        return rows

    def payload_path(self, release_id: str, rel: str, stage: str = "releases") -> Path:
        return self.state_dir / stage / release_id / "payload" / rel

    def write_source(self, name: str, data: bytes) -> Path:
        path = self.base / name
        path.write_bytes(data)
        return path

    def stage_single_ttf(self, release_id: str, rel: str = "system/fonts/Custom.ttf") -> Path:
        data = make_ttf()
        source = self.write_source(f"{release_id}.ttf", data)
        self.ctl(
            "stage-single",
            "--id", release_id,
            "--target", rel,
            "--source", to_msys(source),
            "--sha256", sha256_hex(data),
        )
        return source


class TestPackModule(unittest.TestCase):
    def test_pack_structure_lf_and_unix_permissions(self) -> None:
        with tempfile.TemporaryDirectory(prefix="hyperfonts-pack-") as out_dir:
            output = Path(out_dir) / "hyperfonts-v0.1.0.zip"
            proc = subprocess.run(
                [sys.executable, str(PACK_SCRIPT), "--output", str(output)],
                capture_output=True, text=True, encoding="utf-8", errors="replace",
            )
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            self.assertIn("PACKED", proc.stdout)
            self.assertTrue(output.is_file())
            self.assertIsNone(zipfile.ZipFile(output).testzip())

            with zipfile.ZipFile(output) as zf:
                names = {info.filename for info in zf.infolist() if not info.is_dir()}
                self.assertEqual(REQUIRED_ZIP_FILES, names)
                for info in zf.infolist():
                    rel = info.filename.rstrip("/")
                    mode = (info.external_attr >> 16) & 0o777
                    expected = 0o755 if rel.startswith("bin") or rel.endswith(".sh") else 0o644
                    self.assertEqual(expected, mode, f"bad mode for {info.filename}")
                    self.assertEqual(3, info.create_system, f"bad create_system for {info.filename}")
                    if not info.is_dir():
                        data = zf.read(info.filename)
                        self.assertNotIn(b"\r", data, f"CRLF/CR in {info.filename}")
                        self.assertTrue(data.endswith(b"\n"), f"missing final LF in {info.filename}")
                        if rel.endswith(".sh") or rel.startswith("bin/"):
                            self.assertTrue(data.startswith(b"#!/system/bin/sh\n"))
                prop = zf.read("module.prop").decode("utf-8")
                for expected_line in (
                    "id=hyperfonts",
                    "name=HyperFonts",
                    "version=v0.1.0",
                    "versionCode=4",
                    "author=HyperFonts",
                    "description=",
                ):
                    self.assertIn(expected_line, prop)

    def test_template_files_use_lf(self) -> None:
        for rel in (*SHELL_SCRIPTS, "module.prop"):
            data = (TEMPLATE_DIR / rel).read_bytes()
            self.assertNotIn(b"\r", data, f"CRLF/CR in template/{rel}")


class TestCliStateMachine(ModuleFixture):
    def test_stage_canary_and_commit_do_not_touch_mod_system(self) -> None:
        sentinel = self.mod_dir / "system" / "fonts" / "Existing.ttf"
        sentinel.parent.mkdir(parents=True)
        sentinel.write_bytes(b"sentinel-content")
        before = sha256_hex(sentinel.read_bytes())

        self.ctl("init")
        self.ctl("stage-canary", "--id", "c1", "--token", "tok1")
        self.assertEqual(3, len(self.manifest("c1", "staging")))
        self.assertEqual(b"sentinel-content", sentinel.read_bytes())
        self.assertFalse((self.mod_dir / "system" / "fonts" / ".hyperfonts_m1_canary").exists())

        self.ctl("commit", "--id", "c1")
        self.assertEqual(3, len(self.manifest("c1")))
        self.assertEqual(3, len(list((self.state_dir / "releases" / "c1" / "payload").rglob(".hyperfonts_m1_canary"))))
        self.assertEqual(before, sha256_hex(sentinel.read_bytes()))
        self.assertFalse((self.mod_dir / "system" / "fonts" / ".hyperfonts_m1_canary").exists())
        status = self.status()
        self.assertEqual("apply:c1", status["pending"])
        self.assertEqual("none:none", status["boot_promoted"])
        self.assertEqual("none", status["active"])

    def test_cancel_then_post_fs_data_does_not_touch_mod_system(self) -> None:
        sentinel = self.mod_dir / "system" / "fonts" / "Existing.ttf"
        sentinel.parent.mkdir(parents=True)
        sentinel.write_bytes(b"keep-me")
        self.ctl("init")
        self.ctl("stage-canary", "--id", "c2")
        self.ctl("commit", "--id", "c2")
        self.assertIn("CANCELLED", self.ctl("cancel").stdout)
        self.assertIn("NO_PENDING", self.ctl("cancel").stdout)
        self.assertFalse((self.state_dir / "state" / "pending.env").exists())

        self.post_fs_data()
        self.assertEqual(b"keep-me", sentinel.read_bytes())
        self.assertFalse((self.mod_dir / "system" / "fonts" / ".hyperfonts_m1_canary").exists())
        self.assertTrue((self.state_dir / "runtime" / "boot_trace.log").is_file())
        status = self.status()
        self.assertEqual("none:none", status["pending"])
        self.assertEqual("none:none", status["boot_promoted"])
        self.assertEqual("none", status["active"])

    def test_stage_single_accepts_ttf_and_rejects_invalid_inputs(self) -> None:
        self.ctl("init")
        data = make_ttf()
        source = self.write_source("valid.ttf", data)
        self.ctl(
            "stage-single",
            "--id", "s1",
            "--target", "system/fonts/Custom.ttf",
            "--source", to_msys(source),
            "--sha256", sha256_hex(data),
        )
        rows = self.manifest("s1", "staging")
        self.assertEqual(1, len(rows))
        self.assertEqual("system/fonts/Custom.ttf", rows[0][0])
        self.assertEqual(sha256_hex(data), rows[0][1])
        self.assertEqual(len(data), rows[0][2])
        self.assertEqual(data, self.payload_path("s1", "system/fonts/Custom.ttf", "staging").read_bytes())

        bad_ttf = self.write_source("bad.ttf", b"BAD!" + b"\x00" * 60)
        empty = self.write_source("empty.ttf", b"")
        bad_cases = [
            ("path traversal parent", "system/fonts/../fonts/Evil.ttf", source, None),
            ("path traversal subdir", "system/fonts/sub/Evil.ttf", source, None),
            ("whitelist vendor", "vendor/fonts/Evil.ttf", source, None),
            ("whitelist app", "system/app/Evil.ttf", source, None),
            ("whitelist bare", "fonts/Evil.ttf", source, None),
            ("illegal space", "system/fonts/Bad Name.ttf", source, None),
            ("illegal shell meta", "system/fonts/a;b.ttf", source, None),
            ("dot dot name", "system/fonts/..", source, None),
            ("empty name", "system/fonts/", source, None),
            ("bad sfnt magic", "system/fonts/Bad.ttf", bad_ttf, None),
            ("empty source", "system/fonts/Empty.ttf", empty, None),
            ("sha256 mismatch", "system/fonts/WrongHash.ttf", source, "0" * 64),
        ]
        for label, target, src, expected_sha in bad_cases:
            with self.subTest(case=label):
                args = ["stage-single", "--id", "bad", "--target", target, "--source", to_msys(src)]
                if expected_sha is not None:
                    args += ["--sha256", expected_sha]
                proc = self.ctl(*args, check=False)
                self.assertNotEqual(0, proc.returncode, f"should reject: {label}")
                self.assertFalse((self.state_dir / "staging" / "bad").exists())

        unknown = self.ctl("not-a-command", check=False)
        self.assertNotEqual(0, unknown.returncode)

    def test_post_fs_data_promotes_pending_and_writes_trace(self) -> None:
        old = self.mod_dir / "system" / "fonts" / "Old.ttf"
        old.parent.mkdir(parents=True)
        old.write_bytes(b"old-font")
        self.ctl("init")
        self.ctl("stage-canary", "--id", "c3", "--token", "boot")
        self.ctl("commit", "--id", "c3")

        self.post_fs_data()
        trace = (self.state_dir / "runtime" / "boot_trace.log").read_text(encoding="utf-8")
        for needle in (
            "stage=post-fs-data start",
            "mounts_before=",
            "promote-pending rc=0",
            "mounts_after=",
            "stage=post-fs-data end",
            "overlay",
        ):
            self.assertIn(needle, trace)

        canary = self.mod_dir / "system" / "fonts" / ".hyperfonts_m1_canary"
        self.assertTrue(canary.is_file())
        self.assertEqual(
            self.payload_path("c3", "system/fonts/.hyperfonts_m1_canary").read_bytes(),
            canary.read_bytes(),
        )
        self.assertFalse(old.exists())
        for part in ("product", "system_ext"):
            link = self.mod_dir / part
            self.assertTrue(link.is_symlink(), f"missing partition link {part}")
            self.assertEqual(f"system/{part}", os.readlink(link).replace("\\", "/").rstrip("/"))
        status = self.status()
        self.assertEqual("apply:c3", status["boot_promoted"])
        self.assertEqual("none:none", status["pending"])
        self.assertEqual("1", status["payload_present"])

    def test_disabled_module_skips_promotion(self) -> None:
        old = self.mod_dir / "system" / "fonts" / "Old.ttf"
        old.parent.mkdir(parents=True)
        old.write_bytes(b"old-font")
        (self.mod_dir / "disable").write_text("1", encoding="utf-8")
        self.ctl("init")
        self.ctl("stage-canary", "--id", "c4")
        self.ctl("commit", "--id", "c4")

        self.post_fs_data()
        trace = (self.state_dir / "runtime" / "boot_trace.log").read_text(encoding="utf-8")
        self.assertIn("promote-pending rc=0 output=SKIPPED module_disabled", trace)
        self.assertEqual(b"old-font", old.read_bytes())
        self.assertFalse((self.mod_dir / "system" / "fonts" / ".hyperfonts_m1_canary").exists())
        status = self.status()
        self.assertEqual("1", status["module_disabled"])
        self.assertEqual("apply:c4", status["pending"])
        self.assertEqual("none:none", status["boot_promoted"])

    def test_tampered_release_preserves_existing_system(self) -> None:
        old = self.mod_dir / "system" / "fonts" / "Old.ttf"
        old.parent.mkdir(parents=True)
        old.write_bytes(b"untouched-font")
        self.ctl("init")
        self.ctl("stage-canary", "--id", "c5")
        self.ctl("commit", "--id", "c5")

        tampered = self.payload_path("c5", "system/fonts/.hyperfonts_m1_canary")
        tampered.write_bytes(b"tampered after commit")

        self.post_fs_data()
        trace = (self.state_dir / "runtime" / "boot_trace.log").read_text(encoding="utf-8")
        self.assertIn("promote-pending rc=1", trace)
        self.assertEqual(b"untouched-font", old.read_bytes())
        self.assertFalse((self.mod_dir / "system" / "fonts" / ".hyperfonts_m1_canary").exists())
        self.assertTrue((self.state_dir / "state" / "pending.failed.env").is_file())
        self.assertFalse((self.state_dir / "state" / "pending.env").exists())
        status = self.status()
        self.assertEqual("none:none", status["boot_promoted"])
        self.assertEqual("none:none", status["pending"])
        self.assertNotEqual("none", status["last_error"])

    def test_verify_matches_and_mismatches(self) -> None:
        self.ctl("init")
        self.stage_single_ttf("v1")
        self.ctl("commit", "--id", "v1")
        self.ctl("promote-pending")

        mounted = self.sysroot / "system" / "fonts" / "Custom.ttf"
        shutil.copyfile(self.payload_path("v1", "system/fonts/Custom.ttf"), mounted)
        proc = self.ctl("verify")
        self.assertIn("VERIFIED", proc.stdout)
        self.assertNotIn("MISMATCH", proc.stdout)
        status = self.status()
        self.assertEqual("v1", status["active"])
        self.assertEqual("v1", status["last_verified"])
        self.assertEqual("none:none", status["boot_promoted"])

        self.ctl("rollback", "--to-empty")
        self.ctl("promote-pending")
        proc = self.ctl("verify")
        self.assertIn("VERIFIED_CLEAR", proc.stdout)
        status = self.status()
        self.assertEqual("none", status["active"])
        self.assertEqual("v1", status["last_verified"])

        self.stage_single_ttf("v2", "system/product/fonts/Product.ttf")
        self.ctl("commit", "--id", "v2")
        self.ctl("promote-pending")
        bad_mounted = self.sysroot / "product" / "fonts" / "Product.ttf"
        bad_mounted.write_bytes(b"XXXX" + make_ttf()[4:])
        proc = self.ctl("verify", check=False)
        self.assertNotEqual(0, proc.returncode)
        self.assertIn("MISMATCH", proc.stdout + proc.stderr)
        status = self.status()
        self.assertEqual("none", status["active"])
        self.assertEqual("apply:v2", status["boot_promoted"])
        self.assertIn("mismatch", status["last_error"])

    def test_rollback_full_flow(self) -> None:
        self.ctl("init")
        data = make_ttf()
        source = self.write_source("rollback.ttf", data)
        rel = "system/fonts/Rollback.ttf"
        self.ctl(
            "stage-single",
            "--id", "r1",
            "--target", rel,
            "--source", to_msys(source),
        )
        self.ctl("commit", "--id", "r1")
        self.post_fs_data()
        payload = self.payload_path("r1", rel)
        mounted = self.sysroot / "system" / "fonts" / "Rollback.ttf"
        shutil.copyfile(payload, mounted)
        self.assertIn("VERIFIED", self.ctl("verify").stdout)
        self.assertEqual("r1", self.status()["active"])
        self.assertEqual("r1", self.status()["last_verified"])

        # Rollback to empty: pending -> reboot promotion -> verify clear.
        self.assertIn("PENDING_CLEAR", self.ctl("rollback", "--to-empty").stdout)
        self.assertEqual("clear:none", self.status()["pending"])
        self.post_fs_data()
        self.assertFalse((self.mod_dir / "system").exists())
        self.assertEqual("clear:none", self.status()["boot_promoted"])
        self.assertIn("VERIFIED_CLEAR", self.ctl("verify").stdout)
        self.assertEqual("none", self.status()["active"])
        self.assertEqual("r1", self.status()["last_verified"])
        mounted.unlink()

        # Rollback to last verified: pending -> reboot promotion -> verify apply.
        self.assertIn("PENDING_APPLY id=r1", self.ctl("rollback", "--to-last-verified").stdout)
        self.assertEqual("apply:r1", self.status()["pending"])
        self.post_fs_data()
        self.assertEqual(data, (self.mod_dir / "system" / "fonts" / "Rollback.ttf").read_bytes())
        self.assertEqual("apply:r1", self.status()["boot_promoted"])
        shutil.copyfile(payload, mounted)
        self.assertIn("VERIFIED", self.ctl("verify").stdout)
        self.assertEqual("r1", self.status()["active"])
        self.assertEqual("r1", self.status()["last_verified"])

    def test_record_baseline_never_factory_when_theme_dir_exists(self) -> None:
        self.ctl("init")
        # 1) data/system/theme/fonts present -> current_visible.
        self.ctl("record-baseline", "--mode", "default")
        status = self.status()
        self.assertEqual("current_visible", status["baseline"])
        baseline = (self.state_dir / "state" / "baseline.env").read_text(encoding="utf-8")
        self.assertIn("THEME_DIR_EXISTS=1", baseline)
        self.assertIn("THEME_FONTS_DIR_EXISTS=1", baseline)
        self.assertNotIn("BASELINE_KIND=factory_baseline", baseline)

        # 2) Only resident theme_webview pointing to /system/fonts -> factory_baseline.
        shutil.rmtree(self.sysroot / "data" / "system" / "theme" / "fonts")
        webview = self.sysroot / "data" / "system" / "fonts" / "theme_webview"
        webview.mkdir(parents=True)
        roboto = webview / "Roboto-Regular.ttf"
        os.symlink("/system/fonts/MiSansVF.ttf", roboto)
        self.ctl("record-baseline", "--mode", "default")
        baseline = (self.state_dir / "state" / "baseline.env").read_text(encoding="utf-8")
        self.assertIn("THEME_DIR_EXISTS=0", baseline)
        self.assertIn("THEME_WEBVIEW_DIR_EXISTS=1", baseline)
        self.assertIn("BASELINE_KIND=factory_baseline", baseline)
        self.assertEqual("factory_baseline", self.status()["baseline"])

        # 3) theme_webview/Roboto-Regular.ttf pointing into /data/system/theme/ -> current_visible.
        roboto.unlink()
        os.symlink("/data/system/theme/fonts/Roboto-Regular.ttf", roboto)
        self.ctl("record-baseline", "--mode", "default")
        baseline = (self.state_dir / "state" / "baseline.env").read_text(encoding="utf-8")
        self.assertIn("THEME_DIR_EXISTS=1", baseline)
        self.assertIn("BASELINE_KIND=current_visible", baseline)
        self.assertEqual("current_visible", self.status()["baseline"])

        # 4) MiSansVF_Overlay.ttf symlink pointing into /data/system/theme/ -> current_visible.
        roboto.unlink()
        os.symlink("/system/fonts/MiSansVF.ttf", roboto)
        overlay = self.sysroot / "system" / "fonts" / "MiSansVF_Overlay.ttf"
        os.symlink("/data/system/theme/fonts/MiSansVF_Overlay.ttf", overlay)
        self.ctl("record-baseline", "--mode", "default")
        baseline = (self.state_dir / "state" / "baseline.env").read_text(encoding="utf-8")
        self.assertIn("THEME_DIR_EXISTS=1", baseline)
        self.assertIn("BASELINE_KIND=current_visible", baseline)
        self.assertEqual("current_visible", self.status()["baseline"])

    def test_customize_sh_is_source_safe(self) -> None:
        customize = (TEMPLATE_DIR / "customize.sh").read_text(encoding="utf-8")
        self.assertIn("command -v abort", customize)
        self.assertIn("return 1 2>/dev/null || exit 1", customize)
        self.assertNotIn("\nexit 0", customize)

        script = (
            'MODPATH="$1"; . "$MODPATH/customize.sh"; '
            'rc=$?; printf "AFTER_SOURCE rc=%s\\n" "$rc"; '
            '[ "$rc" -eq 0 ] && printf "OUTER_OK\\n"'
        )
        proc = subprocess.run(
            [SH, "-c", script, "_", to_msys(self.mod_dir)],
            env=self.env, capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
        self.assertIn("AFTER_SOURCE rc=0", proc.stdout)
        self.assertIn("OUTER_OK", proc.stdout)
        self.assertTrue((self.state_dir / "state" / "active.env").is_file())

    def test_promote_pending_sets_readable_modes_under_strict_umask(self) -> None:
        ctl_source = (TEMPLATE_DIR / "bin" / "hyperfonts-ctl").read_text(encoding="utf-8")
        self.assertIn("umask 0022", ctl_source)
        self.assertIn("chmod 0755", ctl_source)
        self.assertIn("chmod 0644", ctl_source)

        real_chmod = subprocess.run(
            [SH, "-c", "command -v chmod"], capture_output=True, text=True, check=True
        ).stdout.strip()
        fakebin = self.base / "fakebin"
        fakebin.mkdir()
        chmod_log = self.base / "chmod.log"
        wrapper = fakebin / "chmod"
        wrapper.write_text(
            "#!/bin/sh\n"
            f'printf \'%s\\n\' "$*" >> "{to_msys(chmod_log)}"\n'
            f'exec "{real_chmod}" "$@"\n',
            encoding="utf-8",
        )
        wrapper.chmod(0o755)
        env = self.env.copy()
        env["PATH"] = f"{to_msys(fakebin)}:{env.get('PATH', '')}"

        self.ctl("init")
        self.stage_single_ttf("p1", "system/fonts/Perm.ttf")
        self.ctl("commit", "--id", "p1")
        proc = subprocess.run(
            [SH, "-c", 'umask 0077; exec sh "$1" promote-pending', "_", to_msys(self.ctl_path)],
            env=env, capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
        self.assertIn("PROMOTED_APPLY id=p1", proc.stdout)
        promoted = self.mod_dir / "system" / "fonts" / "Perm.ttf"
        self.assertEqual(
            self.payload_path("p1", "system/fonts/Perm.ttf").read_bytes(),
            promoted.read_bytes(),
        )
        self.assertTrue(os.access(promoted, os.R_OK))
        log = chmod_log.read_text(encoding="utf-8")
        next_dir = self.mod_dir / ".system_next"
        self.assertIn(f"0755 {to_msys(next_dir)}", log)
        self.assertIn(f"0755 {to_msys(next_dir / 'fonts')}", log)
        self.assertIn(f"0644 {to_msys(next_dir / 'fonts' / 'Perm.ttf')}", log)

    def test_stage_single_cleans_up_staging_dir_after_copy_failure(self) -> None:
        real_sha = subprocess.run(
            [SH, "-c", "command -v sha256sum"], capture_output=True, text=True, check=True
        ).stdout.strip()
        fakebin = self.base / "fakebin"
        fakebin.mkdir()
        counter = self.base / "sha_count"
        wrapper = fakebin / "sha256sum"
        wrapper.write_text(
            "#!/bin/sh\n"
            f'n=0; [ -f "{to_msys(counter)}" ] && n=$(cat "{to_msys(counter)}")\n'
            f'n=$((n + 1)); printf \'%s\\n\' "$n" > "{to_msys(counter)}"\n'
            '[ "$n" -eq 2 ] && exit 1\n'
            f'exec "{real_sha}" "$@"\n',
            encoding="utf-8",
        )
        wrapper.chmod(0o755)
        env = self.env.copy()
        env["PATH"] = f"{to_msys(fakebin)}:{env.get('PATH', '')}"

        self.ctl("init")
        source = self.write_source("fail-cleanup.ttf", make_ttf())
        proc = subprocess.run(
            [SH, to_msys(self.ctl_path), "stage-single", "--id", "fail1",
             "--target", "system/fonts/Cleanup.ttf", "--source", to_msys(source)],
            env=env, capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        self.assertNotEqual(0, proc.returncode)
        self.assertIn("ERROR:", proc.stderr)
        self.assertFalse((self.state_dir / "staging" / "fail1").exists())

    def test_service_logs_fonts_mount_snapshot(self) -> None:
        self.mounts_file.write_text(
            "tmpfs /product overlay ro 0 0\n"
            "KSU /data/adb/modules/hyperfonts overlay ro 0 0\n"
            "magisk /data/adb/modules/hyperfonts/system/fonts tmpfs rw 0 0\n",
            encoding="utf-8",
        )
        self.run_sh(self.mod_dir / "service.sh")
        trace = (self.state_dir / "runtime" / "boot_trace.log").read_text(encoding="utf-8")
        self.assertIn("stage=service", trace)
        self.assertIn("system/fonts", trace)


class TestM3BundleAndPreflight(ModuleFixture):
    PREFLIGHT_KEYS = frozenset({
        "theme_override",
        "theme_fonts_dir",
        "theme_webview_target",
        "misans_overlay_target",
        "product_misansvf_sha256",
        "config_fingerprint",
        "baseline_config_fingerprint",
        "config_fingerprint_status",
        "baseline_xml_ready",
        "module_disabled",
    })

    def setUp(self) -> None:
        super().setUp()
        self.src_seq = 0

    def clean_default_font_state(self) -> None:
        shutil.rmtree(self.sysroot / "data" / "system" / "theme" / "fonts")
        webview = self.sysroot / "data" / "system" / "fonts" / "theme_webview"
        webview.mkdir(parents=True)
        os.symlink("/system/fonts/MiSansVF.ttf", webview / "Roboto-Regular.ttf")

    def write_sys_xml(self, rel: str, text: str) -> Path:
        path = self.sysroot / rel.lstrip("/")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(text.encode("utf-8"))
        return path

    @staticmethod
    def xml_data(tag: str = "default") -> bytes:
        return (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            f'<familyset name="{tag}"><family>Test</family></familyset>\n'
        ).encode("utf-8")

    def preflight(self) -> dict[str, str]:
        proc = self.ctl("preflight")
        result = {}
        for line in proc.stdout.splitlines():
            if "=" in line:
                key, value = line.split("=", 1)
                result[key] = value
        self.assertEqual(self.PREFLIGHT_KEYS, set(result))
        return result

    def bundle_entry(self, target: str, data: bytes, digest: str | None = None) -> list[str]:
        self.src_seq += 1
        source = self.write_source(f"bundle-src-{self.src_seq}", data)
        return ["--entry", target, to_msys(source), digest if digest is not None else sha256_hex(data)]

    def snapshot_tree(self, root: Path) -> dict[str, bytes]:
        return {
            str(path.relative_to(root)).replace("\\", "/"): path.read_bytes()
            for path in sorted(root.rglob("*")) if path.is_file()
        }

    def test_preflight_read_only_and_fingerprint_states(self) -> None:
        self.ctl("init")
        # Fresh state: no baseline, no config files, no cached XML.
        before = self.snapshot_tree(self.state_dir)
        pf = self.preflight()
        self.assertEqual(before, self.snapshot_tree(self.state_dir))
        self.assertEqual("absent", pf["config_fingerprint"])
        self.assertEqual("absent", pf["baseline_config_fingerprint"])
        self.assertEqual("no_baseline", pf["config_fingerprint_status"])
        self.assertEqual("0", pf["baseline_xml_ready"])
        self.assertEqual("1", pf["theme_override"])
        self.assertEqual("1", pf["theme_fonts_dir"])
        self.assertEqual("0", pf["module_disabled"])
        self.assertEqual(8, len(self.status()))

        # Clean default font state with resident theme_webview and product font.
        self.clean_default_font_state()
        prod = self.sysroot / "product" / "fonts" / "MiSansVF.ttf"
        prod.write_bytes(b"product-miSansVF-payload")
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>main</familyset>")
        self.write_sys_xml("/system_ext/etc/hyper_font_fallback.xml", "<familyset>fallback</familyset>")
        self.ctl("record-baseline", "--mode", "default")

        before = self.snapshot_tree(self.state_dir)
        pf = self.preflight()
        self.assertEqual(before, self.snapshot_tree(self.state_dir))
        self.assertEqual("0", pf["theme_override"])
        self.assertEqual("0", pf["theme_fonts_dir"])
        self.assertEqual("/system/fonts/MiSansVF.ttf", pf["theme_webview_target"])
        self.assertEqual("absent", pf["misans_overlay_target"])
        self.assertEqual(sha256_hex(prod.read_bytes()), pf["product_misansvf_sha256"])
        self.assertRegex(pf["config_fingerprint"], r"^[0-9a-f]{64}$")
        self.assertEqual(pf["config_fingerprint"], pf["baseline_config_fingerprint"])
        self.assertEqual("match", pf["config_fingerprint_status"])
        self.assertEqual("1", pf["baseline_xml_ready"])
        self.assertEqual("factory_baseline", self.status()["baseline"])
        self.assertIn(f"CONFIG_FINGERPRINT={pf['config_fingerprint']}",
                      (self.state_dir / "state" / "baseline.env").read_text(encoding="utf-8"))

        # OTA-like system XML change -> changed status; still read-only.
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>ota-updated</familyset>")
        before = self.snapshot_tree(self.state_dir)
        pf = self.preflight()
        self.assertEqual(before, self.snapshot_tree(self.state_dir))
        self.assertEqual("changed", pf["config_fingerprint_status"])
        self.assertNotEqual(pf["config_fingerprint"], pf["baseline_config_fingerprint"])

        # Theme override via webview symlink -> theme_override=1, no writes.
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>main</familyset>")
        roboto = self.sysroot / "data" / "system" / "fonts" / "theme_webview" / "Roboto-Regular.ttf"
        roboto.unlink()
        os.symlink("/data/system/theme/fonts/Roboto-Regular.ttf", roboto)
        before = self.snapshot_tree(self.state_dir)
        pf = self.preflight()
        self.assertEqual(before, self.snapshot_tree(self.state_dir))
        self.assertEqual("1", pf["theme_override"])
        self.assertEqual("/data/system/theme/fonts/Roboto-Regular.ttf", pf["theme_webview_target"])
        self.assertEqual("match", pf["config_fingerprint_status"])

        # Theme override via MiSansVF_Overlay.ttf symlink and disabled module.
        roboto.unlink()
        os.symlink("/system/fonts/MiSansVF.ttf", roboto)
        overlay = self.sysroot / "system" / "fonts" / "MiSansVF_Overlay.ttf"
        os.symlink("/data/system/theme/fonts/MiSansVF_Overlay.ttf", overlay)
        (self.mod_dir / "disable").write_text("1", encoding="utf-8")
        before = self.snapshot_tree(self.state_dir)
        pf = self.preflight()
        self.assertEqual(before, self.snapshot_tree(self.state_dir))
        self.assertEqual("1", pf["theme_override"])
        self.assertEqual("/data/system/theme/fonts/MiSansVF_Overlay.ttf", pf["misans_overlay_target"])
        self.assertEqual("1", pf["module_disabled"])

    def test_stage_bundle_full_commit_boot_verify_rollback_flow(self) -> None:
        self.clean_default_font_state()
        original = self.mod_dir / "system" / "fonts" / "Original.ttf"
        original.parent.mkdir(parents=True)
        original.write_bytes(b"original-font")
        self.ctl("init")

        ttf = make_ttf()
        main_xml = self.xml_data("main")
        fallback_xml = self.xml_data("fallback")
        args = ["stage-bundle", "--id", "bundle1"]
        args += self.bundle_entry("system/fonts/Custom.ttf", ttf)
        args += self.bundle_entry("system/system_ext/etc/hyper_fonts.xml", main_xml)
        args += self.bundle_entry("system/system_ext/etc/hyper_font_fallback.xml", fallback_xml)
        proc = self.ctl(*args)
        self.assertIn("STAGED_BUNDLE id=bundle1 entries=3", proc.stdout)

        rows = self.manifest("bundle1", "staging")
        self.assertEqual(3, len(rows))
        self.assertEqual(
            ["system/fonts/Custom.ttf",
             "system/system_ext/etc/hyper_fonts.xml",
             "system/system_ext/etc/hyper_font_fallback.xml"],
            [row[0] for row in rows],
        )
        self.assertEqual(["font", "xml", "xml"], [row[3] for row in rows])
        release_env = (self.state_dir / "staging" / "bundle1" / "release.env").read_text(encoding="utf-8")
        self.assertIn("KIND=bundle\n", release_env)
        self.assertIn("CONFIG_FINGERPRINT=none\n", release_env)
        self.assertEqual(b"original-font", original.read_bytes())

        self.assertIn("COMMITTED id=bundle1", self.ctl("commit", "--id", "bundle1").stdout)
        self.assertEqual(b"original-font", original.read_bytes())
        self.post_fs_data()
        self.assertEqual(ttf, (self.mod_dir / "system" / "fonts" / "Custom.ttf").read_bytes())
        self.assertEqual(main_xml,
                         (self.mod_dir / "system" / "system_ext" / "etc" / "hyper_fonts.xml").read_bytes())
        self.assertEqual(fallback_xml,
                         (self.mod_dir / "system" / "system_ext" / "etc" / "hyper_font_fallback.xml").read_bytes())
        self.assertFalse(original.exists())

        # Simulate metainstall overlay becoming visible at $SYS_ROOT, then verify.
        shutil.copyfile(self.payload_path("bundle1", "system/fonts/Custom.ttf"),
                        self.sysroot / "system" / "fonts" / "Custom.ttf")
        for name in ("hyper_fonts.xml", "hyper_font_fallback.xml"):
            shutil.copyfile(self.payload_path("bundle1", f"system/system_ext/etc/{name}"),
                            self.sysroot / "system_ext" / "etc" / name)
        self.assertIn("VERIFIED", self.ctl("verify").stdout)
        self.assertEqual("bundle1", self.status()["active"])
        self.assertEqual("bundle1", self.status()["last_verified"])

        # Rollback to empty -> boot -> verify clear.
        self.assertIn("PENDING_CLEAR", self.ctl("rollback", "--to-empty").stdout)
        self.post_fs_data()
        self.assertFalse((self.mod_dir / "system").exists())
        self.assertIn("VERIFIED_CLEAR", self.ctl("verify").stdout)
        self.assertEqual("none", self.status()["active"])
        self.assertEqual("bundle1", self.status()["last_verified"])
        (self.sysroot / "system" / "fonts" / "Custom.ttf").unlink()
        for name in ("hyper_fonts.xml", "hyper_font_fallback.xml"):
            (self.sysroot / "system_ext" / "etc" / name).unlink()

        # Rollback to last verified -> boot -> verify apply.
        self.assertIn("PENDING_APPLY id=bundle1", self.ctl("rollback", "--to-last-verified").stdout)
        self.post_fs_data()
        self.assertEqual(ttf, (self.mod_dir / "system" / "fonts" / "Custom.ttf").read_bytes())
        shutil.copyfile(self.payload_path("bundle1", "system/fonts/Custom.ttf"),
                        self.sysroot / "system" / "fonts" / "Custom.ttf")
        for name in ("hyper_fonts.xml", "hyper_font_fallback.xml"):
            shutil.copyfile(self.payload_path("bundle1", f"system/system_ext/etc/{name}"),
                            self.sysroot / "system_ext" / "etc" / name)
        self.assertIn("VERIFIED", self.ctl("verify").stdout)
        self.assertEqual("bundle1", self.status()["active"])

    def test_stage_bundle_rejects_invalid_inputs_and_cleans_staging(self) -> None:
        self.clean_default_font_state()
        self.ctl("init")
        ttf = make_ttf()
        good_xml = self.xml_data()
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>current</familyset>")
        sentinel = self.mod_dir / "system" / "fonts" / "Existing.ttf"
        sentinel.parent.mkdir(parents=True)
        sentinel.write_bytes(b"untouched")

        bad_cases = [
            ("duplicate target",
             self.bundle_entry("system/fonts/Custom.ttf", ttf)
             + self.bundle_entry("system/fonts/Custom.ttf", ttf),
             "duplicate target", None),
            ("illegal traversal path",
             self.bundle_entry("system/fonts/../fonts/Evil.ttf", ttf),
             "target not allowed", None),
            ("illegal whitelist path",
             self.bundle_entry("vendor/fonts/Evil.ttf", ttf),
             "target not allowed", None),
            ("truncated xml",
             self.bundle_entry("system/system_ext/etc/hyper_fonts.xml", b"<familyset><family>"),
             "invalid XML content", None),
            ("xml with NUL byte",
             self.bundle_entry("system/system_ext/etc/hyper_fonts.xml", b"<familyset>\x00</familyset>"),
             "invalid XML content", None),
            ("xml outside system_ext/etc",
             self.bundle_entry("system/product/fonts/Stray.xml", good_xml),
             "xml target must be under system/system_ext/etc/", None),
            ("wrong sha256",
             ["--entry", "system/fonts/Custom.ttf",
              to_msys(self.write_source("wrong-sha.ttf", ttf)), "0" * 64],
             "sha256", None),
            ("bad SFNT magic",
             self.bundle_entry("system/fonts/Bad.ttf", b"BAD!" + b"\x00" * 60),
             "invalid SFNT magic", None),
            ("stale config fingerprint",
             self.bundle_entry("system/fonts/Custom.ttf", ttf),
             "config fingerprint mismatch", "f" * 64),
            ("no entries", [], "at least one --entry", None),
        ]
        for label, entry_args, expected_error, cfg_fp in bad_cases:
            with self.subTest(case=label):
                args = ["stage-bundle", "--id", "bad"]
                if cfg_fp is not None:
                    args += ["--config-fingerprint", cfg_fp]
                args += entry_args
                proc = self.ctl(*args, check=False)
                self.assertNotEqual(0, proc.returncode, f"should reject: {label}")
                self.assertIn(expected_error, proc.stdout + proc.stderr)
                self.assertFalse((self.state_dir / "staging" / "bad").exists())
                self.assertEqual(b"untouched", sentinel.read_bytes())

        # Theme override active -> explicit refusal before any staging work.
        (self.sysroot / "data" / "system" / "theme" / "fonts").mkdir(parents=True)
        proc = self.ctl("stage-bundle", "--id", "bad",
                        *self.bundle_entry("system/fonts/Custom.ttf", ttf), check=False)
        self.assertNotEqual(0, proc.returncode)
        self.assertIn("ERROR: theme override active; refusing to stage bundle", proc.stderr)
        self.assertFalse((self.state_dir / "staging" / "bad").exists())

    def test_stage_bundle_accepts_uppercase_hex_digests(self) -> None:
        self.clean_default_font_state()
        self.ctl("init")
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>current</familyset>")
        cfg_fp = self.preflight()["config_fingerprint"].upper()
        self.assertRegex(cfg_fp, r"^[0-9A-F]{64}$")

        ttf = make_ttf()
        main_xml = self.xml_data("upper")
        args = ["stage-bundle", "--id", "bundle-upper", "--config-fingerprint", cfg_fp]
        args += self.bundle_entry("system/fonts/Custom.ttf", ttf, sha256_hex(ttf).upper())
        args += self.bundle_entry("system/system_ext/etc/hyper_fonts.xml",
                                  main_xml, sha256_hex(main_xml).upper())
        proc = self.ctl(*args)
        self.assertIn("STAGED_BUNDLE id=bundle-upper entries=2", proc.stdout)

        rows = self.manifest("bundle-upper", "staging")
        self.assertEqual(2, len(rows))
        self.assertEqual([sha256_hex(ttf), sha256_hex(main_xml)], [row[1] for row in rows])
        self.assertEqual(ttf,
                         self.payload_path("bundle-upper", "system/fonts/Custom.ttf", "staging").read_bytes())
        self.assertEqual(main_xml,
                         self.payload_path("bundle-upper", "system/system_ext/etc/hyper_fonts.xml",
                                           "staging").read_bytes())
        release_env = (self.state_dir / "staging" / "bundle-upper" / "release.env").read_text(encoding="utf-8")
        self.assertIn("CONFIG_FINGERPRINT=" + cfg_fp.lower() + "\n", release_env)

    def test_stage_bundle_cleans_staging_on_copy_hash_failure(self) -> None:
        self.clean_default_font_state()
        self.ctl("init")
        real_sha = subprocess.run(
            [SH, "-c", "command -v sha256sum"], capture_output=True, text=True, check=True
        ).stdout.strip()
        fakebin = self.base / "fakebin"
        fakebin.mkdir()
        counter = self.base / "sha_count"
        wrapper = fakebin / "sha256sum"
        wrapper.write_text(
            "#!/bin/sh\n"
            f'n=0; [ -f "{to_msys(counter)}" ] && n=$(cat "{to_msys(counter)}")\n'
            f'n=$((n + 1)); printf \'%s\\n\' "$n" > "{to_msys(counter)}"\n'
            '[ "$n" -eq 2 ] && exit 1\n'
            f'exec "{real_sha}" "$@"\n',
            encoding="utf-8",
        )
        wrapper.chmod(0o755)
        env = self.env.copy()
        env["PATH"] = f"{to_msys(fakebin)}:{env.get('PATH', '')}"

        args = [SH, to_msys(self.ctl_path), "stage-bundle", "--id", "fail-bundle"]
        args += self.bundle_entry("system/fonts/Custom.ttf", make_ttf())
        proc = subprocess.run(
            args, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace"
        )
        self.assertNotEqual(0, proc.returncode)
        self.assertIn("ERROR:", proc.stderr)
        self.assertFalse((self.state_dir / "staging" / "fail-bundle").exists())

    def test_promote_pending_rejects_stale_config_fingerprint_after_ota(self) -> None:
        self.clean_default_font_state()
        sentinel = self.mod_dir / "system" / "fonts" / "Existing.ttf"
        sentinel.parent.mkdir(parents=True)
        sentinel.write_bytes(b"keep-current")
        self.ctl("init")
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>pre-ota</familyset>")
        original_fp = self.preflight()["config_fingerprint"]
        self.assertRegex(original_fp, r"^[0-9a-f]{64}$")

        ttf = make_ttf()
        args = ["stage-bundle", "--id", "ota-bundle", "--config-fingerprint", original_fp]
        args += self.bundle_entry("system/fonts/Custom.ttf", ttf)
        self.assertIn("STAGED_BUNDLE id=ota-bundle entries=1", self.ctl(*args).stdout)
        self.assertIn("CONFIG_FINGERPRINT=" + original_fp,
                      (self.state_dir / "staging" / "ota-bundle" / "release.env").read_text(encoding="utf-8"))
        self.ctl("commit", "--id", "ota-bundle")

        # Simulate an OTA changing the system XML before reboot/promotion.
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>post-ota</familyset>")
        new_fp = self.preflight()["config_fingerprint"]
        self.assertNotEqual(original_fp, new_fp)
        self.post_fs_data()
        trace = (self.state_dir / "runtime" / "boot_trace.log").read_text(encoding="utf-8")
        self.assertIn("promote-pending rc=1", trace)
        self.assertIn("system config fingerprint changed since staging: ota-bundle", trace)
        self.assertEqual(b"keep-current", sentinel.read_bytes())
        self.assertFalse((self.mod_dir / "system" / "fonts" / "Custom.ttf").exists())
        self.assertTrue((self.state_dir / "state" / "pending.failed.env").is_file())
        self.assertFalse((self.state_dir / "state" / "pending.env").exists())
        self.assertIn("fingerprint changed", self.status()["last_error"])
        boot_env = (self.state_dir / "runtime" / "boot_config_fingerprint.env").read_text(encoding="utf-8")
        self.assertIn(f"CONFIG_FINGERPRINT={new_fp}", boot_env)

    def test_boot_captures_fingerprint_and_baseline_xml_with_active_overlay(self) -> None:
        self.clean_default_font_state()
        self.ctl("init")
        main_xml = b"<familyset>factory-main</familyset>"
        fallback_xml = b"<familyset>factory-fallback</familyset>"
        main_path = self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", main_xml.decode("utf-8"))
        fallback_path = self.write_sys_xml("/system_ext/etc/hyper_font_fallback.xml",
                                           fallback_xml.decode("utf-8"))
        self.ctl("record-baseline", "--mode", "default")
        baseline_fp = self.preflight()["config_fingerprint"]
        self.assertRegex(baseline_fp, r"^[0-9a-f]{64}$")
        self.assertEqual("1", self.preflight()["baseline_xml_ready"])

        # Boot with no pending: post-fs-data captures pre-mount state.
        self.post_fs_data()
        boot_env = (self.state_dir / "runtime" / "boot_config_fingerprint.env").read_text(encoding="utf-8")
        self.assertIn(f"CONFIG_FINGERPRINT={baseline_fp}", boot_env)
        self.assertIn("CAPTURED_AT=", boot_env)
        snap_env = (self.state_dir / "baseline_xml" / "fingerprint.env").read_text(encoding="utf-8")
        self.assertIn(f"CONFIG_FINGERPRINT={baseline_fp}", snap_env)
        self.assertEqual(main_path.read_bytes(),
                         (self.state_dir / "baseline_xml" / "hyper_fonts.xml").read_bytes())
        self.assertEqual(fallback_path.read_bytes(),
                         (self.state_dir / "baseline_xml" / "hyper_font_fallback.xml").read_bytes())

        # Simulate an active XML overlay making the live sysroot look different.
        (self.mod_dir / "system" / "system_ext" / "etc").mkdir(parents=True)
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>overlaid</familyset>")
        self.write_sys_xml("/system_ext/etc/hyper_font_fallback.xml", "<familyset>overlaid-fallback</familyset>")
        pf = self.preflight()
        self.assertEqual(baseline_fp, pf["config_fingerprint"])
        self.assertEqual(baseline_fp, pf["baseline_config_fingerprint"])
        self.assertEqual("match", pf["config_fingerprint_status"])
        self.assertEqual("1", pf["baseline_xml_ready"])
        self.assertEqual(main_xml, (self.state_dir / "baseline_xml" / "hyper_fonts.xml").read_bytes())
        self.assertEqual(fallback_xml, (self.state_dir / "baseline_xml" / "hyper_font_fallback.xml").read_bytes())

    def test_record_baseline_uses_boot_fingerprint_under_active_xml_overlay(self) -> None:
        self.clean_default_font_state()
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>factory-main</familyset>")
        self.write_sys_xml("/system_ext/etc/hyper_font_fallback.xml", "<familyset>factory-fallback</familyset>")

        # Boot captures the real pre-mount partition fingerprint.
        self.post_fs_data()
        boot_env = (self.state_dir / "runtime" / "boot_config_fingerprint.env").read_text(encoding="utf-8")
        boot_fp = next(
            line.split("=", 1)[1]
            for line in boot_env.splitlines()
            if line.startswith("CONFIG_FINGERPRINT=")
        )
        self.assertRegex(boot_fp, r"^[0-9a-f]{64}$")

        # Active XML overlay makes the live sysroot look different from the partition.
        (self.mod_dir / "system" / "system_ext" / "etc").mkdir(parents=True)
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", "<familyset>overlaid-main</familyset>")
        self.write_sys_xml("/system_ext/etc/hyper_font_fallback.xml", "<familyset>overlaid-fallback</familyset>")
        overlaid_fp = sha256_hex(
            (
                "/system_ext/etc/hyper_fonts.xml=" + sha256_hex(b"<familyset>overlaid-main</familyset>") + "\n"
                "/system_ext/etc/hyper_font_fallback.xml=" +
                sha256_hex(b"<familyset>overlaid-fallback</familyset>") + "\n"
                "/product/etc/mi_fonts_customization.xml=absent\n"
                "/product/etc/misans_variable_fonts.xml=absent\n"
            ).encode("utf-8")
        )
        self.assertNotEqual(boot_fp, overlaid_fp)

        # Re-scanning baseline must preserve the boot fingerprint, not the overlaid one.
        self.ctl("record-baseline", "--mode", "default")
        pf = self.preflight()
        self.assertEqual("match", pf["config_fingerprint_status"])
        self.assertEqual(boot_fp, pf["config_fingerprint"])
        self.assertEqual(boot_fp, pf["baseline_config_fingerprint"])
        self.assertNotEqual(overlaid_fp, pf["baseline_config_fingerprint"])
        baseline_env = (self.state_dir / "state" / "baseline.env").read_text(encoding="utf-8")
        self.assertIn(f"CONFIG_FINGERPRINT={boot_fp}", baseline_env)

    def test_snapshot_system_xml_self_heals_incomplete_cached_xml(self) -> None:
        self.clean_default_font_state()
        self.ctl("init")
        main_xml = b"<familyset>factory-main</familyset>"
        fallback_xml = b"<familyset>factory-fallback</familyset>"
        self.write_sys_xml("/system_ext/etc/hyper_fonts.xml", main_xml.decode("utf-8"))
        self.write_sys_xml("/system_ext/etc/hyper_font_fallback.xml", fallback_xml.decode("utf-8"))
        self.ctl("record-baseline", "--mode", "default")
        cfg_fp = self.preflight()["config_fingerprint"]
        self.assertEqual("1", self.preflight()["baseline_xml_ready"])

        snap_dir = self.state_dir / "baseline_xml"
        main_snap = snap_dir / "hyper_fonts.xml"
        fallback_snap = snap_dir / "hyper_font_fallback.xml"
        self.assertEqual(main_xml, main_snap.read_bytes())
        self.assertEqual(fallback_xml, fallback_snap.read_bytes())

        def break_cache() -> None:
            main_snap.unlink()
            fallback_snap.unlink()
            (snap_dir / "fingerprint.env").write_text(
                f"CONFIG_FINGERPRINT={cfg_fp}\nCAPTURED_AT=19700101T000000Z\n",
                encoding="utf-8",
            )
            self.assertEqual("0", self.preflight()["baseline_xml_ready"])

        def assert_healed() -> None:
            self.assertEqual(main_xml, main_snap.read_bytes())
            self.assertEqual(fallback_xml, fallback_snap.read_bytes())
            self.assertEqual("1", self.preflight()["baseline_xml_ready"])

        # Matching fingerprint but missing XML copies must not short-circuit.
        break_cache()
        self.ctl("record-baseline", "--mode", "default")
        assert_healed()

        # Partial cache (only one XML missing) must also be repaired.
        main_snap.unlink()
        self.assertEqual("0", self.preflight()["baseline_xml_ready"])
        self.ctl("record-baseline", "--mode", "default")
        assert_healed()

        # Same self-healing path via post-fs-data / promote-pending.
        break_cache()
        self.post_fs_data()
        trace = (self.state_dir / "runtime" / "boot_trace.log").read_text(encoding="utf-8")
        self.assertIn("promote-pending rc=0", trace)
        self.assertNotIn("Is a directory", trace)
        assert_healed()


class TestShellSyntax(unittest.TestCase):
    def test_no_unescaped_pipe_in_parameter_truncation(self) -> None:
        # mksh treats an unescaped | inside ${var%%...} / ${var##...} as
        # extended-glob alternation, silently yielding empty strings.
        scripts = sorted(
            path for path in TEMPLATE_DIR.rglob("*")
            if path.is_file() and (
                path.suffix == ".sh"
                or path.parent.name == "bin"
                or path.read_bytes().startswith(b"#!/system/bin/sh\n")
            )
        )
        self.assertTrue(scripts)
        self.assertTrue(set(SHELL_SCRIPTS) <= {
            str(path.relative_to(TEMPLATE_DIR)).replace("\\", "/") for path in scripts
        })
        expansion_re = re.compile(r"\$\{[A-Za-z_][A-Za-z0-9_]*([%#]{1,2})([^}]*)\}")
        for path in scripts:
            rel = str(path.relative_to(TEMPLATE_DIR)).replace("\\", "/")
            with self.subTest(script=rel):
                text = path.read_text(encoding="utf-8")
                for match in expansion_re.finditer(text):
                    self.assertNotRegex(
                        match.group(2),
                        r"(?<!\\)\|",
                        f"{rel}: mksh alternation in parameter truncation: {match.group(0)}",
                    )

    def test_sh_n_all_scripts(self) -> None:
        for rel in SHELL_SCRIPTS:
            with self.subTest(script=rel):
                proc = subprocess.run(
                    [SH, "-n", to_msys(TEMPLATE_DIR / rel)],
                    capture_output=True, text=True, encoding="utf-8", errors="replace",
                )
                self.assertEqual(0, proc.returncode, f"{rel}: {proc.stderr}")
                self.assertEqual("", proc.stderr.strip())


if __name__ == "__main__":
    unittest.main()
