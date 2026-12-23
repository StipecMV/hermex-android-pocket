#!/usr/bin/env python3
"""Tests for ci/generate_android_localization_catalog.py (run: python3 ci/generate_android_localization_catalog_test.py)."""

from __future__ import annotations

import json
import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import generate_android_localization_catalog as catalog  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]

# The eleven Move-to-Hermes keys whose iOS source carries a `%1$#@arg1@` plural substitution
# (#561). Each pair is the Android resource name and the number of runtime arguments the
# key's `localizedString(key, …)` call site passes (the chat count first).
MOVE_TO_HERMES_KEYS: dict[str, int] = {
    "l10n_4a9fc5be50404e17": 2,
    "l10n_e5d3cd6139a04679": 2,
    "l10n_1778ccdd8db54461": 3,
    "l10n_6cd0c9851045aa72": 2,
    "l10n_aec2530d909af01c": 2,
    "l10n_c1d5aa766d44b1b8": 2,
    "l10n_5e252a0c4faa1ea8": 2,
    "l10n_d753d9f21bee20af": 2,
    "l10n_993b888e9bad383e": 2,
    "l10n_71ad5fc49c145f35": 2,
    "l10n_3718f68701825068": 2,
}

STRING_TAG = re.compile(r'<string name="(?P<name>l10n_[0-9a-f]+)" formatted="false">(?P<value>[^<]*)</string>')


def substitution_payload(plural: dict[str, str], specifier: str = "lld", arg_num: int = 1) -> dict:
    return {
        "stringUnit": {"state": "translated", "value": f"%{arg_num}$#@arg1@"},
        "substitutions": {
            "arg1": {
                "argNum": arg_num,
                "formatSpecifier": specifier,
                "variations": {
                    "plural": {
                        category: {"stringUnit": {"state": "translated", "value": value}}
                        for category, value in plural.items()
                    }
                },
            }
        },
    }


def catalog_files() -> list[Path]:
    return sorted((ROOT / "android" / "app" / "src" / "main" / "res").glob("values*/localization_catalog.xml"))


def unescape_xml_value(raw: str) -> str:
    value = raw.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    if value.startswith('"') and value.endswith('"'):
        value = value[1:-1]
    return (
        value.replace('\\"', '"')
        .replace("\\n", "\n")
        .replace("\\\\", "\\")
    )


def format_android_positional(template: str, *arguments: object) -> str:
    """Android's positional `%1$d`/`%2$s` substitution, for checking the generated templates."""

    def replace(match: re.Match[str]) -> str:
        index = int(match.group(1))
        kind = match.group(2)
        argument = arguments[index - 1]
        assert kind == ("d" if isinstance(argument, int) else "s"), (template, argument)
        return str(argument)

    return re.sub(r"%(\d+)\$([ds])", replace, template)


class SubstitutionTests(unittest.TestCase):
    def test_resolves_plural_substitution_to_positional_android_format(self) -> None:
        payload = substitution_payload(
            {
                "one": "%arg chat on %2$@ is still running.",
                "other": "%arg chats on %2$@ are still running.",
            }
        )
        self.assertEqual(
            catalog.localized_value(payload),
            "%1$d chats on %2$s are still running.",
        )

    def test_falls_back_to_one_when_other_is_missing(self) -> None:
        payload = substitution_payload({"one": "%arg chat on %2$@ is still running."})
        self.assertEqual(catalog.localized_value(payload), "%1$d chat on %2$s is still running.")

    def test_keeps_a_second_argument_positional(self) -> None:
        payload = substitution_payload(
            {"other": "At the last count, %arg chats were only on %2$@."}
        )
        self.assertEqual(
            catalog.localized_value(payload),
            "At the last count, %1$d chats were only on %2$s.",
        )

    def test_plain_values_are_unchanged(self) -> None:
        payload = {"stringUnit": {"value": "Save"}}
        self.assertEqual(catalog.localized_value(payload), "Save")

    def test_xml_content_refuses_a_leaked_substitution_reference(self) -> None:
        entries = {
            "%lld chats on %@ are still running.": {
                "localizations": {
                    "en": {"stringUnit": {"state": "translated", "value": "%1$#@arg1@"}}
                }
            }
        }
        with self.assertRaises(SystemExit) as raised:
            catalog.xml_content("en", entries, {}, {}, {})
        self.assertIn("#@", str(raised.exception))


class GeneratedCatalogTests(unittest.TestCase):
    def test_no_catalog_value_contains_an_ios_substitution_placeholder(self) -> None:
        files = catalog_files()
        self.assertEqual(len(files), len(catalog.LOCALE_DIRECTORIES))
        for path in files:
            text = path.read_text(encoding="utf-8")
            self.assertNotIn("#@", text, f"iOS substitution placeholder leaked into {path.name}")
            self.assertNotIn("%arg", text, f"iOS substitution argument leaked into {path.name}")

    def test_generator_output_has_no_substitution_placeholder(self) -> None:
        source = json.loads(
            (ROOT / "HermesMobile" / "Resources" / "Localizable.xcstrings").read_text(encoding="utf-8")
        )
        entries = source["strings"]
        for locale in ("en", "ja"):
            generated = catalog.xml_content(locale, entries, {}, {}, {})
            self.assertNotIn("#@", generated)
            self.assertNotIn("%arg", generated)

    def test_move_to_hermes_keys_format_with_their_arguments_in_every_locale(self) -> None:
        for path in catalog_files():
            values = {
                match.group("name"): unescape_xml_value(match.group("value"))
                for match in STRING_TAG.finditer(path.read_text(encoding="utf-8"))
            }
            for resource, argument_count in MOVE_TO_HERMES_KEYS.items():
                self.assertIn(resource, values, f"{resource} missing from {path}")
                template = values[resource]
                numbers = sorted({int(number) for number in re.findall(r"%(\d+)\$", template)})
                self.assertEqual(
                    numbers,
                    list(range(1, argument_count + 1)),
                    f"{resource} in {path.name}: {template!r}",
                )
                self.assertIn("%1$d", template)
                for resource_number in range(2, argument_count + 1):
                    self.assertIn(f"%{resource_number}$s", template)
                arguments: list[object] = [2, "Laptop"] + ["Desktop"] * (argument_count - 2)
                rendered = format_android_positional(template, *arguments)
                self.assertNotIn("%", rendered, f"{resource} in {path.name}: {rendered!r}")
                self.assertIn("2", rendered)
                self.assertIn("Laptop", rendered)
                if argument_count == 3:
                    self.assertIn("Desktop", rendered)

    def test_default_locale_keeps_the_ios_wording(self) -> None:
        values = {
            match.group("name"): unescape_xml_value(match.group("value"))
            for match in STRING_TAG.finditer(
                (ROOT / "android" / "app" / "src" / "main" / "res" / "values" / "localization_catalog.xml")
                .read_text(encoding="utf-8")
            )
        }
        self.assertEqual(
            values["l10n_6cd0c9851045aa72"],
            "%1$d chats on %2$s are still running. Move once they finish, so no reply is lost.",
        )
        self.assertEqual(
            values["l10n_1778ccdd8db54461"],
            "%1$d chats may exist only on %2$s: %3$s.",
        )


if __name__ == "__main__":
    unittest.main()
