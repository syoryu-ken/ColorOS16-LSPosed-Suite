#!/usr/bin/env python3
"""
Automated APK Audit & Suite Inventory Generator for ColorOS 16 LSPosed Modules.

Zero Gradle dependency — uses Python 3 standard library + Android SDK Build-Tools
(apksigner, aapt2, dexdump) to audit every signed release APK under:
    /home/antigravity/*/releases/*-signed.apk

Checks performed per APK:
  1. APK signature verification via `apksigner verify --verbose --print-certs`
  2. Extraction & validation of `META-INF/xposed/module.prop`,
     `META-INF/xposed/java_init.list`, and `META-INF/xposed/scope.list`
  3. Binary manifest inspection via `aapt2 dump xmltree ... --file AndroidManifest.xml`
     (`package`, `versionName`, `versionCode`, `XposedProvider`, `TileService`s)
  4. Full multi-DEX scan via `dexdump` confirming ZERO bundled
     `io.github.libxposed.api` and ZERO `de.robv.android.xposed` classes,
     plus confirming all `java_init.list` entry classes exist in DEX
  5. SHA-256 digest and exact byte / MiB size calculation
  6. Terminal summary table + JSON manifest (`suite_inventory.json`)
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass, field
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from typing import Any
import zipfile

DEFAULT_WORKSPACE = Path("/home/antigravity")
DEFAULT_BUILD_TOOLS = Path("/opt/android-sdk/build-tools/35.0.0")
DEFAULT_OUTPUT_JSON = Path("/home/antigravity/SuiteTools/suite_inventory.json")

RECOMMENDED_PROJECTS = {"ColorOSNova", "QuickFlow"}
STANDALONE_BEAUTIFICATION_PROJECTS = {
    "DualWall",
    "EdgeAura",
    "GlassDock",
    "LiquidNav",
    "LockZen",
    "PulseBar",
}
KNOWN_EXTRA_PROJECTS = {
    "AppVault",
    "AutoClean",
    "FloatDock",
    "HapticCraft",
    "ScreenTone",
    "VolumePro",
}

FORBIDDEN_LIBXPOSED_API_PREFIX = "Lio/github/libxposed/api/"
FORBIDDEN_LEGACY_XPOSED_PREFIX = "Lde/robv/android/xposed/"
LIBXPOSED_SERVICE_PREFIX = "Lio/github/libxposed/service/"

XPOSED_PROVIDER_CLASS = "io.github.libxposed.service.XposedProvider"
QS_TILE_PERMISSION = "android.permission.BIND_QUICK_SETTINGS_TILE"
QS_TILE_ACTION = "android.service.quicksettings.action.QS_TILE"
MODULE_SETTINGS_CATEGORY = "de.robv.android.xposed.category.MODULE_SETTINGS"
LAUNCHER_CATEGORY = "android.intent.category.LAUNCHER"

# Regex patterns for aapt2 dump xmltree
_RE_ELEMENT = re.compile(r"^(\s*)E:\s+(\S+)")
_RE_ATTR = re.compile(r"^(\s*)A:\s+([^=\s]+)=(.*)$")
_RE_QUOTED_STR = re.compile(r'^"((?:[^"\\]|\\.)*)"')
_RE_RAW_STR = re.compile(r'\(Raw:\s+"((?:[^"\\]|\\.)*)"\)\s*$')
_RE_HEX_INT = re.compile(r"(?:\(type\s+0x[0-9a-fA-F]+\))?0x([0-9a-fA-F]+)$")
_RE_DEC_INT = re.compile(r"^-?\d+$")

# Regex patterns for dexdump
_RE_DEX_OPENED = re.compile(r"^Opened '.*?:([^']+)', DEX version '([^']+)'")
_RE_CLASS_DESC = re.compile(r"^\s*Class descriptor\s*:\s*'([^']+)'")


class Ansi:
    """ANSI color helpers with automatic disable support."""

    def __init__(self, enabled: bool) -> None:
        self.enabled = enabled

    def wrap(self, text: str, code: str) -> str:
        if not self.enabled:
            return text
        return f"\033[{code}m{text}\033[0m"

    def bold(self, text: str) -> str:
        return self.wrap(text, "1")

    def dim(self, text: str) -> str:
        return self.wrap(text, "2")

    def green(self, text: str) -> str:
        return self.wrap(text, "32")

    def bold_green(self, text: str) -> str:
        return self.wrap(text, "1;32")

    def red(self, text: str) -> str:
        return self.wrap(text, "31")

    def bold_red(self, text: str) -> str:
        return self.wrap(text, "1;31")

    def yellow(self, text: str) -> str:
        return self.wrap(text, "33")

    def cyan(self, text: str) -> str:
        return self.wrap(text, "36")

    def bold_cyan(self, text: str) -> str:
        return self.wrap(text, "1;36")

    def magenta(self, text: str) -> str:
        return self.wrap(text, "35")


@dataclass
class XmlNode:
    tag: str
    indent: int
    attrs: dict[str, Any] = field(default_factory=dict)
    children: list["XmlNode"] = field(default_factory=list)


def classify_project(project_name: str) -> str:
    if project_name in RECOMMENDED_PROJECTS:
        return "recommended"
    if project_name in STANDALONE_BEAUTIFICATION_PROJECTS:
        return "standalone_beautification"
    if project_name in KNOWN_EXTRA_PROJECTS:
        return "extras"
    return "extras"


def compute_sha256(file_path: Path) -> str:
    digest = hashlib.sha256()
    with file_path.open("rb") as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


def run_cmd(cmd: list[str], timeout: int = 120) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        check=False,
    )


def verify_apk_signature(apksigner_bin: Path, apk_path: Path) -> dict[str, Any]:
    proc = run_cmd([str(apksigner_bin), "verify", "--verbose", "--print-certs", str(apk_path)])
    stdout = proc.stdout
    stderr = proc.stderr

    schemes: dict[str, bool] = {}
    scheme_patterns = {
        "v1": r"Verified using v1 scheme.*?:\s*(true|false)",
        "v2": r"Verified using v2 scheme.*?:\s*(true|false)",
        "v3": r"Verified using v3 scheme \(APK Signature Scheme v3\):\s*(true|false)",
        "v3.1": r"Verified using v3\.1 scheme.*?:\s*(true|false)",
        "v4": r"Verified using v4 scheme.*?:\s*(true|false)",
    }
    for key, pattern in scheme_patterns.items():
        match = re.search(pattern, stdout)
        if match:
            schemes[key] = match.group(1).lower() == "true"

    dn_match = re.search(r"Signer #1 certificate DN:\s*(.+)", stdout)
    cert_sha256_match = re.search(r"Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]+)", stdout)
    key_alg_match = re.search(r"Signer #1 key algorithm:\s*(.+)", stdout)
    key_size_match = re.search(r"Signer #1 key size \(bits\):\s*(\d+)", stdout)

    verified = proc.returncode == 0 and any(line.strip() == "Verifies" for line in stdout.splitlines())
    active_schemes = [k for k, v in schemes.items() if v]

    warnings = [
        line.strip()
        for line in (stdout + "\n" + stderr).splitlines()
        if line.strip().startswith("WARNING:")
    ]
    errors = [
        line.strip()
        for line in (stdout + "\n" + stderr).splitlines()
        if line.strip().startswith(("ERROR:", "DOES NOT VERIFY"))
    ]

    return {
        "verified": verified,
        "return_code": proc.returncode,
        "schemes": schemes,
        "active_schemes": active_schemes,
        "signer_dn": dn_match.group(1).strip() if dn_match else None,
        "cert_sha256": cert_sha256_match.group(1).lower() if cert_sha256_match else None,
        "key_algorithm": key_alg_match.group(1).strip() if key_alg_match else None,
        "key_size_bits": int(key_size_match.group(1)) if key_size_match else None,
        "warnings": warnings,
        "errors": errors,
    }


def extract_xposed_metadata(apk_path: Path) -> tuple[dict[str, Any], list[str]]:
    """Extracts META-INF/xposed/* metadata and returns (metadata_dict, dex_filenames)."""
    with zipfile.ZipFile(apk_path, "r") as zf:
        names = set(zf.namelist())
        dex_files = sorted(n for n in names if n.endswith(".dex"))

        def read_entry(entry_path: str) -> str | None:
            if entry_path not in names:
                return None
            return zf.read(entry_path).decode("utf-8", errors="replace")

        prop_raw = read_entry("META-INF/xposed/module.prop")
        java_init_raw = read_entry("META-INF/xposed/java_init.list")
        scope_raw = read_entry("META-INF/xposed/scope.list")

    props: dict[str, str] = {}
    if prop_raw is not None:
        for line in prop_raw.splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("#") or "=" not in stripped:
                continue
            k, v = stripped.split("=", 1)
            props[k.strip()] = v.strip()

    def parse_list_file(raw: str | None) -> list[str]:
        if raw is None:
            return []
        result: list[str] = []
        for line in raw.splitlines():
            stripped = line.strip()
            if stripped and not stripped.startswith("#"):
                result.append(stripped)
        return result

    java_init_entries = parse_list_file(java_init_raw)
    scope_entries = parse_list_file(scope_raw)

    metadata = {
        "module_prop_present": prop_raw is not None,
        "module_prop": props,
        "java_init_present": java_init_raw is not None,
        "java_init": java_init_entries,
        "scope_list_present": scope_raw is not None,
        "scope": scope_entries,
    }
    return metadata, dex_files


def _normalize_attr_name(raw_name: str) -> str:
    name = raw_name
    android_ns = "http://schemas.android.com/apk/res/android:"
    if name.startswith(android_ns):
        name = "android:" + name[len(android_ns):]
    # Strip trailing resource ID like (0x01010003)
    name = re.sub(r"\(0x[0-9a-fA-F]+\)$", "", name)
    return name


def _parse_attr_value(raw_val: str) -> Any:
    val = raw_val.strip()
    if val == "true":
        return True
    if val == "false":
        return False
    if val == "(type 0x12)0xffffffff" or val == "(type 0x12)0x1":
        return True
    if val == "(type 0x12)0x0":
        return False
    raw_match = _RE_RAW_STR.search(val)
    if raw_match:
        return raw_match.group(1)
    q_match = _RE_QUOTED_STR.match(val)
    if q_match:
        return q_match.group(1)
    if _RE_DEC_INT.match(val):
        return int(val)
    hex_match = _RE_HEX_INT.match(val)
    if hex_match:
        return int(hex_match.group(1), 16)
    return val


def parse_xmltree(xmltree_text: str) -> XmlNode:
    root = XmlNode(tag="__root__", indent=-1)
    stack: list[XmlNode] = [root]

    for line in xmltree_text.splitlines():
        e_match = _RE_ELEMENT.match(line)
        if e_match:
            indent = len(e_match.group(1))
            tag = e_match.group(2)
            while len(stack) > 1 and stack[-1].indent >= indent:
                stack.pop()
            node = XmlNode(tag=tag, indent=indent)
            stack[-1].children.append(node)
            stack.append(node)
            continue

        a_match = _RE_ATTR.match(line)
        if a_match and len(stack) > 1:
            attr_name = _normalize_attr_name(a_match.group(2))
            attr_val = _parse_attr_value(a_match.group(3))
            stack[-1].attrs[attr_name] = attr_val

    return root


def _resolve_component_name(name: str | None, package: str | None) -> str | None:
    if not name:
        return None
    if name.startswith(".") and package:
        return f"{package}{name}"
    if "." not in name and package:
        return f"{package}.{name}"
    return name


def inspect_manifest(aapt2_bin: Path, apk_path: Path) -> dict[str, Any]:
    proc = run_cmd([str(aapt2_bin), "dump", "xmltree", str(apk_path), "--file", "AndroidManifest.xml"])
    if proc.returncode != 0:
        return {
            "parse_ok": False,
            "error": (proc.stderr or proc.stdout).strip(),
            "package": None,
            "version_name": None,
            "version_code": None,
            "min_sdk": None,
            "target_sdk": None,
            "xposed_provider": {
                "present": False,
                "name": None,
                "exported": None,
                "authorities": None,
                "authorities_matches_package": False,
            },
            "tile_services": [],
            "has_module_settings_activity": False,
            "has_launcher_activity": False,
        }

    root = parse_xmltree(proc.stdout)
    manifest = next((c for c in root.children if c.tag == "manifest"), None)
    if manifest is None:
        return {
            "parse_ok": False,
            "error": "No <manifest> root element found in xmltree",
            "package": None,
            "version_name": None,
            "version_code": None,
            "min_sdk": None,
            "target_sdk": None,
            "xposed_provider": {
                "present": False,
                "name": None,
                "exported": None,
                "authorities": None,
                "authorities_matches_package": False,
            },
            "tile_services": [],
            "has_module_settings_activity": False,
            "has_launcher_activity": False,
        }

    package = manifest.attrs.get("package")
    version_name = manifest.attrs.get("android:versionName")
    version_code = manifest.attrs.get("android:versionCode")

    uses_sdk = next((c for c in manifest.children if c.tag == "uses-sdk"), None)
    min_sdk = uses_sdk.attrs.get("android:minSdkVersion") if uses_sdk else None
    target_sdk = uses_sdk.attrs.get("android:targetSdkVersion") if uses_sdk else None

    application = next((c for c in manifest.children if c.tag == "application"), None)

    xposed_provider: dict[str, Any] = {
        "present": False,
        "name": None,
        "exported": None,
        "authorities": None,
        "authorities_matches_package": False,
    }
    tile_services: list[dict[str, Any]] = []
    has_module_settings = False
    has_launcher = False

    if application is not None:
        for child in application.children:
            if child.tag == "provider":
                raw_name = child.attrs.get("android:name")
                full_name = _resolve_component_name(str(raw_name) if raw_name else None, package)
                if full_name == XPOSED_PROVIDER_CLASS or (
                    full_name and full_name.endswith(".XposedProvider")
                ):
                    exported = child.attrs.get("android:exported")
                    authorities = child.attrs.get("android:authorities")
                    expected_auth = f"{package}.XposedService" if package else None
                    xposed_provider = {
                        "present": True,
                        "name": full_name,
                        "exported": exported if isinstance(exported, bool) else None,
                        "authorities": str(authorities) if authorities is not None else None,
                        "authorities_matches_package": (
                            authorities == expected_auth if expected_auth else False
                        ),
                    }

            elif child.tag == "service":
                raw_name = child.attrs.get("android:name")
                full_name = _resolve_component_name(str(raw_name) if raw_name else None, package)
                permission = child.attrs.get("android:permission")
                exported = child.attrs.get("android:exported")
                has_qs_action = False
                for sub in child.children:
                    if sub.tag == "intent-filter":
                        for item in sub.children:
                            if (
                                item.tag == "action"
                                and item.attrs.get("android:name") == QS_TILE_ACTION
                            ):
                                has_qs_action = True
                if permission == QS_TILE_PERMISSION or has_qs_action:
                    short_name = full_name.rsplit(".", 1)[-1] if full_name else "UnknownTileService"
                    tile_services.append(
                        {
                            "name": full_name,
                            "short_name": short_name,
                            "exported": exported if isinstance(exported, bool) else None,
                            "permission": str(permission) if permission is not None else None,
                            "has_qs_tile_action": has_qs_action,
                        }
                    )

            elif child.tag in ("activity", "activity-alias"):
                for sub in child.children:
                    if sub.tag == "intent-filter":
                        for item in sub.children:
                            if item.tag == "category":
                                cat = item.attrs.get("android:name")
                                if cat == MODULE_SETTINGS_CATEGORY:
                                    has_module_settings = True
                                elif cat == LAUNCHER_CATEGORY:
                                    has_launcher = True

    return {
        "parse_ok": True,
        "package": str(package) if package is not None else None,
        "version_name": str(version_name) if version_name is not None else None,
        "version_code": version_code,
        "min_sdk": min_sdk,
        "target_sdk": target_sdk,
        "xposed_provider": xposed_provider,
        "tile_services": tile_services,
        "has_module_settings_activity": has_module_settings,
        "has_launcher_activity": has_launcher,
    }


def _scan_dexdump_target(
    dexdump_bin: Path,
    target_path: Path,
    opened_dexes: list[str],
    class_descriptors: set[str],
    forbidden_api: set[str],
    forbidden_legacy: set[str],
    service_classes: set[str],
) -> tuple[bool, str | None]:
    """Streams dexdump stdout to keep memory footprint minimal."""
    proc = subprocess.Popen(
        [str(dexdump_bin), str(target_path)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    assert proc.stdout is not None
    assert proc.stderr is not None

    for line in proc.stdout:
        if line.startswith("Opened "):
            m_open = _RE_DEX_OPENED.match(line)
            if m_open:
                opened_dexes.append(m_open.group(1))
            continue

        if "Class descriptor" in line:
            m_cls = _RE_CLASS_DESC.match(line)
            if m_cls:
                desc = m_cls.group(1)
                class_descriptors.add(desc)
                if desc.startswith(FORBIDDEN_LIBXPOSED_API_PREFIX) or desc == "Lio/github/libxposed/api;":
                    forbidden_api.add(desc)
                if desc.startswith(FORBIDDEN_LEGACY_XPOSED_PREFIX) or desc == "Lde/robv/android/xposed;":
                    forbidden_legacy.add(desc)
                if desc.startswith(LIBXPOSED_SERVICE_PREFIX):
                    service_classes.add(desc)

    stderr_text = proc.stderr.read().strip()
    ret = proc.wait()
    if ret != 0:
        return False, stderr_text or f"dexdump exited with status {ret}"
    return True, None


def audit_dex_files(
    dexdump_bin: Path,
    apk_path: Path,
    zip_dex_files: list[str],
    java_init_entries: list[str],
) -> dict[str, Any]:
    opened_dexes: list[str] = []
    class_descriptors: set[str] = set()
    forbidden_api: set[str] = set()
    forbidden_legacy: set[str] = set()
    service_classes: set[str] = set()
    errors: list[str] = []

    ok, err = _scan_dexdump_target(
        dexdump_bin,
        apk_path,
        opened_dexes,
        class_descriptors,
        forbidden_api,
        forbidden_legacy,
        service_classes,
    )
    if not ok and err:
        errors.append(err)

    # Guarantee 100% coverage: if any .dex in the ZIP wasn't opened directly by dexdump <apk>,
    # extract and scan it individually.
    scanned_set = set(opened_dexes)
    missing_from_direct = [d for d in zip_dex_files if d not in scanned_set]
    if missing_from_direct:
        with tempfile.TemporaryDirectory(prefix="apk_dex_audit_") as tmp_dir:
            with zipfile.ZipFile(apk_path, "r") as zf:
                for dex_name in missing_from_direct:
                    extracted = Path(tmp_dir) / Path(dex_name).name
                    extracted.write_bytes(zf.read(dex_name))
                    sub_opened: list[str] = []
                    sub_ok, sub_err = _scan_dexdump_target(
                        dexdump_bin,
                        extracted,
                        sub_opened,
                        class_descriptors,
                        forbidden_api,
                        forbidden_legacy,
                        service_classes,
                    )
                    if sub_ok:
                        scanned_set.add(dex_name)
                    elif sub_err:
                        errors.append(f"{dex_name}: {sub_err}")

    missing_init_classes: list[str] = []
    for init_cls in java_init_entries:
        descriptor = f"L{init_cls.replace('.', '/')};"
        if descriptor not in class_descriptors:
            missing_init_classes.append(init_cls)

    all_dex_scanned = len(zip_dex_files) > 0 and set(zip_dex_files).issubset(scanned_set) and not errors

    return {
        "dex_files": zip_dex_files,
        "dex_count": len(zip_dex_files),
        "scanned_dex_files": sorted(scanned_set),
        "all_dex_scanned": all_dex_scanned,
        "total_classes": len(class_descriptors),
        "libxposed_service_classes_count": len(service_classes),
        "forbidden_libxposed_api_classes": sorted(forbidden_api),
        "forbidden_legacy_xposed_classes": sorted(forbidden_legacy),
        "java_init_classes_verified": len(java_init_entries) > 0 and len(missing_init_classes) == 0,
        "missing_java_init_classes": missing_init_classes,
        "errors": errors,
    }


def audit_single_apk(
    apk_path: Path,
    apksigner_bin: Path,
    aapt2_bin: Path,
    dexdump_bin: Path,
) -> dict[str, Any]:
    project_name = apk_path.parent.parent.name
    category = classify_project(project_name)
    size_bytes = apk_path.stat().st_size
    size_mib = round(size_bytes / (1024 * 1024), 4)
    sha256 = compute_sha256(apk_path)

    apksigner_info = verify_apk_signature(apksigner_bin, apk_path)
    xposed_meta, zip_dex_files = extract_xposed_metadata(apk_path)
    manifest_info = inspect_manifest(aapt2_bin, apk_path)
    dex_info = audit_dex_files(
        dexdump_bin,
        apk_path,
        zip_dex_files,
        xposed_meta["java_init"],
    )

    xp = manifest_info["xposed_provider"]
    checks = {
        "apksigner_verified": bool(apksigner_info["verified"]),
        "module_prop_present": bool(
            xposed_meta["module_prop_present"]
            and "minApiVersion" in xposed_meta["module_prop"]
            and "targetApiVersion" in xposed_meta["module_prop"]
        ),
        "java_init_present": bool(xposed_meta["java_init_present"] and len(xposed_meta["java_init"]) > 0),
        "scope_list_present": bool(xposed_meta["scope_list_present"] and len(xposed_meta["scope"]) > 0),
        "manifest_package_and_version": bool(
            manifest_info["parse_ok"]
            and manifest_info["package"]
            and manifest_info["version_name"]
        ),
        "xposed_provider_valid": bool(
            xp["present"] and xp["exported"] is True and bool(xp["authorities"])
        ),
        "zero_libxposed_api_bundled": len(dex_info["forbidden_libxposed_api_classes"]) == 0,
        "zero_legacy_xposed_bundled": len(dex_info["forbidden_legacy_xposed_classes"]) == 0,
        "java_init_in_dex": bool(dex_info["java_init_classes_verified"]),
        "all_dex_scanned": bool(dex_info["all_dex_scanned"]),
    }

    failed_checks = [k for k, v in checks.items() if not v]

    return {
        "project": project_name,
        "category": category,
        "apk_filename": apk_path.name,
        "apk_path": str(apk_path),
        "size_bytes": size_bytes,
        "size_mib": size_mib,
        "sha256": sha256,
        "apksigner": apksigner_info,
        "xposed_metadata": xposed_meta,
        "manifest": manifest_info,
        "dex_audit": dex_info,
        "checks": checks,
        "failed_checks": failed_checks,
        "overall_pass": len(failed_checks) == 0,
    }


def discover_pending_projects(workspace: Path, audited_projects: set[str]) -> list[dict[str, str]]:
    pending: list[dict[str, str]] = []
    if not workspace.is_dir():
        return pending
    for child in sorted(workspace.iterdir()):
        if not child.is_dir() or child.name.startswith("."):
            continue
        if child.name in ("SuiteTools", "scratch", "upload"):
            continue
        if child.name in audited_projects:
            continue
        if (child / "releases").is_dir() or (child / "app" / "src" / "main" / "AndroidManifest.xml").is_file():
            pending.append(
                {
                    "project": child.name,
                    "category": classify_project(child.name),
                    "releases_dir": str(child / "releases"),
                }
            )
    return pending


def _fit(text: str, width: int) -> str:
    if len(text) <= width:
        return text.ljust(width)
    if width <= 1:
        return text[:width]
    return text[: width - 1] + "…"


def render_terminal_report(inventory: dict[str, Any], output_json: Path, color: Ansi) -> None:
    apks: list[dict[str, Any]] = inventory["apks"]
    summary = inventory["summary"]
    pending = summary["pending_projects"]

    print()
    print(color.bold_cyan("════════════════════════════════════════════════════════════════════════════════════════════════════════════════════════"))
    print(color.bold_cyan("  ColorOS 16 LSPosed Suite — Automated APK Security & Metadata Audit"))
    print(color.dim(f"  Workspace: {inventory['workspace_root']}  |  Build-Tools: {inventory['build_tools_dir']}  |  UTC: {inventory['generated_at']}"))
    print(color.bold_cyan("════════════════════════════════════════════════════════════════════════════════════════════════════════════════════════"))

    if not apks:
        print(color.yellow("\n  No signed release APKs found matching */releases/*-signed.apk."))
    else:
        columns = [
            ("Module", 13),
            ("Group", 11),
            ("Package", 24),
            ("Ver", 7),
            ("API", 7),
            ("Size", 8),
            ("Sign", 6),
            ("XProv", 5),
            ("Tiles", 5),
            ("DEX Clean", 9),
            ("SHA-256 (12)", 12),
            ("Result", 6),
        ]
        header = "  " + " ".join(_fit(name, w) for name, w in columns)
        sep = "  " + " ".join("─" * w for _, w in columns)
        print()
        print(color.bold(header))
        print(color.dim(sep))

        group_labels = {
            "recommended": "recommended",
            "standalone_beautification": "standalone",
            "extras": "extras",
        }

        for item in apks:
            props = item["xposed_metadata"]["module_prop"]
            api_str = f"{props.get('minApiVersion', '?')}/{props.get('targetApiVersion', '?')}"
            size_str = f"{item['size_mib']:.2f}M"
            schemes = item["apksigner"]["active_schemes"]
            sign_str = ",".join(schemes) if item["apksigner"]["verified"] else "FAIL"
            xprov_ok = item["checks"]["xposed_provider_valid"]
            xprov_str = "OK" if xprov_ok else "MISS"
            tiles_count = len(item["manifest"]["tile_services"])
            dex_clean = (
                item["checks"]["zero_libxposed_api_bundled"]
                and item["checks"]["zero_legacy_xposed_bundled"]
                and item["checks"]["all_dex_scanned"]
                and item["checks"]["java_init_in_dex"]
            )
            dex_str = "0 leak" if dex_clean else "LEAK!"
            sha_short = item["sha256"][:12]
            status_raw = "PASS" if item["overall_pass"] else "FAIL"

            row_cells = [
                _fit(item["project"], 13),
                _fit(group_labels.get(item["category"], item["category"]), 11),
                _fit(item["manifest"]["package"] or "<missing>", 24),
                _fit(item["manifest"]["version_name"] or "?", 7),
                _fit(api_str, 7),
                _fit(size_str, 8),
                _fit(sign_str, 6),
                _fit(xprov_str, 5),
                _fit(str(tiles_count), 5),
                _fit(dex_str, 9),
                _fit(sha_short, 12),
                _fit(status_raw, 6),
            ]
            # Apply color to key columns without breaking alignment
            row_cells[6] = color.green(row_cells[6]) if item["apksigner"]["verified"] else color.bold_red(row_cells[6])
            row_cells[7] = color.green(row_cells[7]) if xprov_ok else color.bold_red(row_cells[7])
            row_cells[9] = color.green(row_cells[9]) if dex_clean else color.bold_red(row_cells[9])
            row_cells[11] = color.bold_green(row_cells[11]) if item["overall_pass"] else color.bold_red(row_cells[11])

            print("  " + " ".join(row_cells))

        print(color.dim(sep))
        print()
        print(color.bold("  Detailed Metadata & Scope Breakdown:"))
        for item in apks:
            badge = color.bold_green("[PASS]") if item["overall_pass"] else color.bold_red("[FAIL]")
            scope_str = ", ".join(item["xposed_metadata"]["scope"]) or "<none>"
            init_str = ", ".join(item["xposed_metadata"]["java_init"]) or "<none>"
            dex_audit = item["dex_audit"]
            tiles = item["manifest"]["tile_services"]
            tile_str = ", ".join(t["short_name"] for t in tiles) if tiles else "none"
            xp = item["manifest"]["xposed_provider"]
            xp_auth = xp["authorities"] if xp["present"] else "MISSING"

            print(f"  {badge} {color.bold(item['apk_filename'])} ({item['size_mib']:.2f} MiB, {item['size_bytes']:,} B)")
            print(f"         Scope: {color.cyan(scope_str)}  |  Init: {init_str}")
            print(f"         XposedProvider: {xp_auth} (exported={xp['exported']})  |  TileServices: {tile_str}")
            print(
                f"         DEX: {dex_audit['dex_count']} file(s) ({', '.join(dex_audit['dex_files'])}), "
                f"{dex_audit['total_classes']:,} classes, "
                f"libxposed.service={dex_audit['libxposed_service_classes_count']}, "
                f"libxposed.api={len(dex_audit['forbidden_libxposed_api_classes'])}, "
                f"de.robv.xposed={len(dex_audit['forbidden_legacy_xposed_classes'])}"
            )
            print(f"         SHA-256: {color.dim(item['sha256'])}")
            if item["failed_checks"]:
                print(color.bold_red(f"         FAILED CHECKS: {', '.join(item['failed_checks'])}"))

    if pending:
        pending_names = ", ".join(f"{p['project']} ({p['category']})" for p in pending)
        print()
        print(color.yellow(f"  Pending / Not Yet Built ({len(pending)}): {pending_names}"))

    print()
    passed_txt = color.bold_green(f"{summary['passed']} PASS")
    failed_txt = color.bold_red(f"{summary['failed']} FAIL") if summary["failed"] else color.dim("0 FAIL")
    print(
        f"  Summary: {summary['total_apks']} APK(s) audited  |  {passed_txt}  |  {failed_txt}  |  "
        f"Total Size: {summary['total_size_mib']:.2f} MiB"
    )
    print(f"  JSON Inventory: {color.cyan(str(output_json))}")
    print(color.bold_cyan("════════════════════════════════════════════════════════════════════════════════════════════════════════════════════════"))
    print()


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Audit all signed ColorOS 16 LSPosed suite APKs and write suite_inventory.json."
    )
    parser.add_argument(
        "--workspace",
        type=Path,
        default=DEFAULT_WORKSPACE,
        help=f"Workspace root containing module folders (default: {DEFAULT_WORKSPACE})",
    )
    parser.add_argument(
        "--build-tools",
        type=Path,
        default=DEFAULT_BUILD_TOOLS,
        help=f"Android SDK build-tools directory (default: {DEFAULT_BUILD_TOOLS})",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=DEFAULT_OUTPUT_JSON,
        help=f"Output JSON inventory path (default: {DEFAULT_OUTPUT_JSON})",
    )
    parser.add_argument(
        "--no-color",
        action="store_true",
        help="Disable ANSI color output",
    )
    parser.add_argument(
        "--json-only",
        action="store_true",
        help="Suppress terminal table and print only the JSON inventory to stdout",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv if argv is not None else sys.argv[1:])

    apksigner_bin = args.build_tools / "apksigner"
    aapt2_bin = args.build_tools / "aapt2"
    dexdump_bin = args.build_tools / "dexdump"

    missing_tools = [str(p) for p in (apksigner_bin, aapt2_bin, dexdump_bin) if not p.is_file()]
    if missing_tools:
        print(f"ERROR: Missing required Android build-tools: {', '.join(missing_tools)}", file=sys.stderr)
        return 2

    apk_paths = sorted(args.workspace.glob("*/releases/*-signed.apk"))
    results: list[dict[str, Any]] = []
    for apk_path in apk_paths:
        results.append(audit_single_apk(apk_path, apksigner_bin, aapt2_bin, dexdump_bin))

    audited_projects = {r["project"] for r in results}
    pending_projects = discover_pending_projects(args.workspace, audited_projects)

    total_bytes = sum(r["size_bytes"] for r in results)
    passed_count = sum(1 for r in results if r["overall_pass"])
    failed_count = len(results) - passed_count

    inventory: dict[str, Any] = {
        "schema_version": 1,
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "workspace_root": str(args.workspace),
        "build_tools_dir": str(args.build_tools),
        "summary": {
            "total_apks": len(results),
            "passed": passed_count,
            "failed": failed_count,
            "total_size_bytes": total_bytes,
            "total_size_mib": round(total_bytes / (1024 * 1024), 4),
            "pending_projects": pending_projects,
        },
        "apks": results,
    }

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(inventory, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    if args.json_only:
        print(json.dumps(inventory, indent=2, ensure_ascii=False))
    else:
        use_color = (not args.no_color) and (os.environ.get("NO_COLOR") is None) and sys.stdout.isatty()
        render_terminal_report(inventory, args.output, Ansi(use_color))

    return 0 if failed_count == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
