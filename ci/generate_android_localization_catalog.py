#!/usr/bin/env python3
"""Generate Android resources from the canonical iOS string catalog."""

from __future__ import annotations

import argparse
import hashlib
import html
import json
import re
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "HermesMobile" / "Resources" / "Localizable.xcstrings"
ALIASES_SOURCE = ROOT / "ci" / "android_localization_aliases.json"
SUPPLEMENTAL_SOURCE = ROOT / "ci" / "android_supplemental_localizations.json"
ANDROID_RES = ROOT / "android" / "app" / "src" / "main" / "res"
KOTLIN_OUTPUT = (
    ROOT
    / "android"
    / "app"
    / "src"
    / "main"
    / "java"
    / "com"
    / "uzairansar"
    / "hermex"
    / "ui"
    / "localization"
    / "AndroidLocalizationCatalog.kt"
)

LOCALE_DIRECTORIES = {
    "en": "values",
    "ar": "values-ar",
    "de": "values-de",
    "es": "values-es",
    "fr": "values-fr",
    "he": "values-iw",
    "it": "values-it",
    "ja": "values-ja",
    "ko": "values-ko",
    "nl": "values-nl",
    "pl": "values-pl",
    "pt-BR": "values-pt-rBR",
    "ru": "values-ru",
    "tr": "values-tr",
    "uk": "values-uk",
    "ur": "values-ur",
    "zh-HK": "values-zh-rHK",
    "zh-Hans": "values-zh-rCN",
    "zh-Hant": "values-zh-rTW",
}


# iOS String Catalog plural substitutions: `%1$#@arg1@` references `substitutions.arg1` (#561).
SUBSTITUTION_REFERENCE = re.compile(r"%(\d+)\$#@([A-Za-z0-9_]+)@")
IOS_ARGUMENT = re.compile(r"%(?:(\d+)\$)?(arg|lld|ld|d|@|s)")
ANDROID_ARGUMENT_KINDS = {"lld": "d", "ld": "d", "d": "d", "@": "s", "s": "s"}


def resource_name(key: str) -> str:
    return f"l10n_{hashlib.sha1(key.encode('utf-8')).hexdigest()[:16]}"


def android_substitution_template(
    template: str,
    argument_number: int,
    argument_kind: str,
) -> str:
    """One iOS substitution variation as an Android format string.

    The variation spells its own count `%arg` (the substitution's `argNum`/`formatSpecifier`)
    and any further argument `%2$@`, `%3$@`; Android takes positional `%1$d`, `%2$s` (#561).
    """
    def replace(match: re.Match[str]) -> str:
        written_number, token = match.group(1), match.group(2)
        if token == "arg":
            return f"%{argument_number}${argument_kind}"
        kind = ANDROID_ARGUMENT_KINDS[token]
        if written_number is None:
            return f"%{kind}"
        return f"%{written_number}${kind}"

    return IOS_ARGUMENT.sub(replace, template)


def substitution_value(payload: dict[str, Any]) -> str | None:
    """Resolve an entry whose iOS value is a `%1$#@arg1@` substitution reference.

    iOS stores a pluralised argument as a stringsdict-style `substitutions` entry next to a
    `%1$#@arg1@` reference; the visible sentence lives in `substitutions.arg1.variations.plural`
    (`%arg chats…`). Android has no stringsdict, so the catalog needs the sentence itself with
    positional format arguments (the generic `other` plural wording). Without this the raw
    reference leaked into every `localization_catalog.xml` (#561).
    """
    substitutions = payload.get("substitutions")
    unit = payload.get("stringUnit")
    template = unit.get("value") if isinstance(unit, dict) else None
    if not isinstance(substitutions, dict) or not substitutions or not isinstance(template, str):
        return None
    if not SUBSTITUTION_REFERENCE.search(template):
        return None

    def replace(match: re.Match[str]) -> str:
        substitution = substitutions.get(match.group(2))
        if not isinstance(substitution, dict):
            raise SystemExit(
                f"iOS substitution {match.group(2)!r} has no definition for {template!r}"
            )
        variations = substitution.get("variations")
        plural = variations.get("plural") if isinstance(variations, dict) else None
        if not isinstance(plural, dict):
            raise SystemExit(f"iOS substitution {match.group(2)!r} has no plural variations")
        sentence = None
        for category in ("other", "one"):
            sentence = localized_value(plural.get(category))
            if sentence is not None:
                break
        if sentence is None:
            raise SystemExit(
                f"iOS substitution {match.group(2)!r} has no plural wording for {template!r}"
            )
        specifier = substitution.get("formatSpecifier", "lld")
        return android_substitution_template(
            sentence,
            int(substitution.get("argNum", match.group(1))),
            ANDROID_ARGUMENT_KINDS.get(specifier, "s"),
        )

    return SUBSTITUTION_REFERENCE.sub(replace, template)


def localized_value(payload: dict[str, Any] | None) -> str | None:
    if not payload:
        return None
    substituted = substitution_value(payload)
    if substituted is not None:
        return substituted
    unit = payload.get("stringUnit")
    if isinstance(unit, dict) and isinstance(unit.get("value"), str):
        return unit["value"]
    variations = payload.get("variations")
    if not isinstance(variations, dict):
        return None
    plural = variations.get("plural")
    if isinstance(plural, dict):
        for category in ("other", "one", "zero", "two", "few", "many"):
            value = localized_value(plural.get(category))
            if value is not None:
                return value
    for value in variations.values():
        if isinstance(value, dict):
            resolved = localized_value(value)
            if resolved is not None:
                return resolved
    return None


def plural_values(payload: dict[str, Any] | None) -> dict[str, str]:
    if not payload:
        return {}
    variations = payload.get("variations")
    if not isinstance(variations, dict):
        return {}
    plural = variations.get("plural")
    if not isinstance(plural, dict):
        return {}
    return {
        category: value
        for category in ("zero", "one", "two", "few", "many", "other")
        if (value := localized_value(plural.get(category))) is not None
    }


def android_xml_value(value: str) -> str:
    escaped = (
        value.replace("\\", "\\\\")
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace("\n", "\\n")
        .replace('"', '\\"')
    )
    return html.escape(f'"{escaped}"', quote=False)


def android_plural_xml_value(value: str) -> str:
    android_format = (
        value.replace("%lld", "%d")
        .replace("%ld", "%d")
        .replace("%@", "%s")
    )
    escaped = (
        android_format.replace("\\", "\\\\")
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace("\n", "\\n")
        .replace('"', '\\"')
    )
    return html.escape(f'"{escaped}"', quote=False)


def kotlin_string(value: str) -> str:
    return (
        value.replace("\\", "\\\\")
        .replace('"', '\\"')
        .replace("$", "\\$")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
        .replace("\t", "\\t")
    )


def platform_alias_value(
    alias: dict[str, Any],
    locale: str,
    source_key: str,
    source_entry: dict[str, Any],
) -> str:
    """One platform alias' value for ``locale``: the iOS source text, then replacements.

    ``replace`` runs for every locale (brand swaps such as ``iOS`` → ``Android``);
    ``replaceByLocale`` runs after it for wording that differs per language (an iPhone is a
    "Smartphone" in German and a "スマホ" in Japanese), in the order the keys are written.
    """
    localization = source_entry.get("localizations", {}).get(locale)
    value = localized_value(localization) or source_key
    for old, new in alias.get("replace", {}).items():
        value = value.replace(old, new)
    for old, new in alias.get("replaceByLocale", {}).get(locale, {}).items():
        value = value.replace(old, new)
    return value


def ensure_no_ios_substitution_placeholder(locale: str, key: str, value: str) -> None:
    """Fail if an iOS `%#@arg1@` substitution placeholder survived into an Android value (#561)."""
    if "#@" in value:
        raise SystemExit(
            f"Unresolved iOS placeholder in generated Android catalog ({locale}) for key {key!r}: "
            f"{value!r}"
        )


def has_substitutions(payload: dict[str, Any] | None) -> bool:
    return (
        isinstance(payload, dict)
        and isinstance(payload.get("substitutions"), dict)
        and bool(payload["substitutions"])
    )


def xml_content(
    locale: str,
    entries: dict[str, dict[str, Any]],
    aliases: dict[str, str],
    platform_aliases: dict[str, dict[str, Any]],
    supplemental: dict[str, dict[str, str]],
) -> str:
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<!-- Generated by ci/generate_android_localization_catalog.py. -->",
        '<resources xmlns:tools="http://schemas.android.com/tools">',
    ]
    for key in sorted(entries):
        entry = entries[key]
        localization = entry.get("localizations", {}).get(locale)
        if locale == "en":
            localization = entry.get("localizations", {}).get("en")
            value = localized_value(localization) or key
        else:
            value = localized_value(localization)
            english = entry.get("localizations", {}).get("en")
            if (value is None or "#@" in value) and has_substitutions(english):
                # A locale without the iOS plural substitution falls back to its English
                # sentence instead of the raw `%#@` reference (#561).
                value = localized_value(english) or key
            elif value is None:
                value = key
        ensure_no_ios_substitution_placeholder(locale, key, value)
        lines.append(
            f'    <string name="{resource_name(key)}" formatted="false">{android_xml_value(value)}</string>'
        )
        plurals = plural_values(localization)
        if plurals:
            lines.append(
                f'    <plurals name="{resource_name(key)}" tools:ignore="ImpliedQuantity">'
            )
            fallback_plural = plurals.get("other") or plurals.get("one")
            for category in ("zero", "one", "two", "few", "many", "other"):
                plural_value = plurals.get(category) or fallback_plural
                if plural_value is None:
                    continue
                ensure_no_ios_substitution_placeholder(locale, key, plural_value)
                lines.append(
                    f'        <item quantity="{category}">{android_plural_xml_value(plural_value)}</item>'
                )
            lines.append("    </plurals>")
    for key in sorted(aliases):
        if key in entries:
            continue
        if locale == "en":
            value = key
        else:
            source_entry = entries[aliases[key]]
            value = localized_value(source_entry.get("localizations", {}).get(locale)) or key
        ensure_no_ios_substitution_placeholder(locale, key, value)
        lines.append(
            f'    <string name="{resource_name(key)}" formatted="false">{android_xml_value(value)}</string>'
        )
    for key in sorted(platform_aliases):
        if key in entries or key in aliases:
            continue
        alias = platform_aliases[key]
        value = platform_alias_value(alias, locale, alias["source"], entries[alias["source"]])
        ensure_no_ios_substitution_placeholder(locale, key, value)
        lines.append(
            f'    <string name="{resource_name(key)}" formatted="false">{android_xml_value(value)}</string>'
        )
    for key in sorted(supplemental):
        if key in entries or key in aliases or key in platform_aliases:
            continue
        value = supplemental[key][locale]
        ensure_no_ios_substitution_placeholder(locale, key, value)
        lines.append(
            f'    <string name="{resource_name(key)}" formatted="false">{android_xml_value(value)}</string>'
        )
    lines.append("</resources>")
    return "\n".join(lines) + "\n"


def kotlin_content(
    entries: dict[str, dict[str, Any]],
    aliases: dict[str, str],
    platform_aliases: dict[str, dict[str, Any]],
    supplemental: dict[str, dict[str, str]],
) -> str:
    lines = [
        "// Generated by ci/generate_android_localization_catalog.py.",
        "package com.uzairansar.hermex.ui.localization",
        "",
        "import androidx.annotation.StringRes",
        "import androidx.annotation.PluralsRes",
        "import com.uzairansar.hermex.R",
        "",
        "internal object AndroidLocalizationCatalog {",
        "    private val resourcesByEnglishText: Map<String, Int> = mapOf(",
    ]
    for key in sorted(entries):
        lines.append(f'        "{kotlin_string(key)}" to R.string.{resource_name(key)},')
    for key in sorted(aliases):
        if key in entries:
            continue
        lines.append(f'        "{kotlin_string(key)}" to R.string.{resource_name(key)},')
    for key in sorted(platform_aliases):
        if key in entries or key in aliases:
            continue
        lines.append(f'        "{kotlin_string(key)}" to R.string.{resource_name(key)},')
    for key in sorted(supplemental):
        if key in entries or key in aliases or key in platform_aliases:
            continue
        lines.append(f'        "{kotlin_string(key)}" to R.string.{resource_name(key)},')
    lines.extend(
        [
            "    )",
            "",
            "    private val pluralsByEnglishText: Map<String, Int> = mapOf(",
        ]
    )
    for key in sorted(entries):
        if any(
            plural_values(payload)
            for payload in entries[key].get("localizations", {}).values()
            if isinstance(payload, dict)
        ):
            lines.append(f'        "{kotlin_string(key)}" to R.plurals.{resource_name(key)},')
    lines.extend(
        [
            "    )",
            "",
            f"    const val sourceEntryCount: Int = {len(entries)}",
            "    val entryCount: Int = resourcesByEnglishText.size",
            "",
            "    @StringRes",
            "    fun resourceId(englishText: String): Int? = resourcesByEnglishText[englishText]",
            "",
            "    @PluralsRes",
            "    fun pluralResourceId(englishText: String): Int? = pluralsByEnglishText[englishText]",
            "}",
        ]
    )
    return "\n".join(lines) + "\n"


def write_or_check(path: Path, content: str, check: bool) -> None:
    if check:
        existing = path.read_text(encoding="utf-8") if path.exists() else None
        if existing != content:
            raise SystemExit(f"Generated localization file is stale: {path.relative_to(ROOT)}")
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="Fail if generated files are stale.")
    args = parser.parse_args()
    catalog = json.loads(SOURCE.read_text(encoding="utf-8"))
    entries = catalog.get("strings", {})
    if not isinstance(entries, dict) or not entries:
        raise SystemExit(f"No strings found in {SOURCE}")
    alias_catalog = json.loads(ALIASES_SOURCE.read_text(encoding="utf-8"))
    supplemental = json.loads(SUPPLEMENTAL_SOURCE.read_text(encoding="utf-8"))
    aliases = alias_catalog.get("aliases", {})
    platform_aliases = alias_catalog.get("platform_aliases", {})
    missing_sources = sorted(
        ({*aliases.values()} | {value["source"] for value in platform_aliases.values()}) - set(entries)
    )
    if missing_sources:
        raise SystemExit(f"Localization aliases reference missing iOS keys: {missing_sources}")
    unknown_locales = sorted(
        {
            locale
            for alias in platform_aliases.values()
            for locale in alias.get("replaceByLocale", {})
        }
        - set(LOCALE_DIRECTORIES)
    )
    if unknown_locales:
        raise SystemExit(f"Platform alias replacements name unknown locales: {unknown_locales}")
    required_locales = set(LOCALE_DIRECTORIES)
    incomplete_supplemental = {
        key: sorted(required_locales - set(values))
        for key, values in supplemental.items()
        if required_locales - set(values)
    }
    if incomplete_supplemental:
        raise SystemExit(f"Supplemental Android localizations are incomplete: {incomplete_supplemental}")
    for locale in LOCALE_DIRECTORIES:
        output = ANDROID_RES / LOCALE_DIRECTORIES[locale] / "localization_catalog.xml"
        write_or_check(output, xml_content(locale, entries, aliases, platform_aliases, supplemental), args.check)
    write_or_check(KOTLIN_OUTPUT, kotlin_content(entries, aliases, platform_aliases, supplemental), args.check)
    verb = "Verified" if args.check else "Generated"
    total = len(set(entries) | set(aliases) | set(platform_aliases) | set(supplemental))
    print(f"{verb} {total} Android localization keys from {len(entries)} iOS entries for {len(LOCALE_DIRECTORIES)} locales.")


if __name__ == "__main__":
    main()
