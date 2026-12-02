#!/usr/bin/env python3
"""Shared Kotlin/Compose string-literal scanning for the localization gates.

Both ``ci/migrate_android_compose_literals.py`` and ``ci/check_android_ui_copy.py``
need to answer the same question: "is this a literal user-visible string in Compose
code?".  They share the single scanner in this module so the two gates can never
disagree about what a literal is (comments, triple-quoted strings, escapes and
``$`` interpolation are decided in exactly one place).

The scanner walks Kotlin source once, tracking comment/string state, and reports
string literals that are:

* the first positional argument of a call (``Text("Save")``), or
* the value of a named argument (``title = "Save"``) from a caller-supplied set
  of argument names.

Literals containing ``$`` interpolation are skipped: they are assembled at
runtime and cannot be matched against a catalogue key verbatim.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable, Iterator


@dataclass(frozen=True)
class StringArgument:
    """One decoded string literal passed to a call."""

    value: str
    #: Callee identifier for first-argument literals, ``None`` for named arguments.
    callee: str | None
    #: Named-argument identifier, ``None`` for positional literals.
    argument: str | None
    #: Index of the opening quote in the scanned source.
    start: int
    #: Index one past the closing quote.
    end: int
    #: 1-based line number of the opening quote.
    line: int


def decode_kotlin_string(raw: str) -> str | None:
    """Decode a Kotlin string body; ``None`` when it is interpolated or malformed."""
    if "$" in raw:
        return None
    result: list[str] = []
    index = 0
    escapes = {"n": "\n", "r": "\r", "t": "\t", '"': '"', "'": "'", "\\": "\\"}
    while index < len(raw):
        character = raw[index]
        if character != "\\":
            result.append(character)
            index += 1
            continue
        index += 1
        if index >= len(raw):
            return None
        escaped = raw[index]
        if escaped == "u" and index + 4 < len(raw):
            try:
                result.append(chr(int(raw[index + 1 : index + 5], 16)))
            except ValueError:
                return None
            index += 5
            continue
        replacement = escapes.get(escaped)
        if replacement is None:
            return None
        result.append(replacement)
        index += 1
    return "".join(result)


def string_end(source: str, start: int) -> int | None:
    """Return the index just past the string starting at ``start``.

    Triple-quoted raw strings are not scanned (their closing quotes are ambiguous
    after embedded content); callers treat them as non-catalog copy.
    """
    if source.startswith('"""', start):
        return None
    index = start + 1
    while index < len(source):
        if source[index] == "\\":
            index += 2
            continue
        if source[index] == '"':
            return index + 1
        index += 1
    return None


def skip_space(source: str, index: int) -> int:
    while index < len(source) and source[index].isspace():
        index += 1
    return index


def is_identifier_start(character: str) -> bool:
    return character.isalpha() or character == "_"


def is_identifier_part(character: str) -> bool:
    return character.isalnum() or character == "_"


def line_number(source: str, index: int) -> int:
    return source.count("\n", 0, index) + 1


def _literal_at(source: str, quote: int) -> tuple[str, int, int] | None:
    """Decode the literal starting at ``quote``; returns (value, start, end)."""
    end = string_end(source, quote)
    if end is None:
        return None
    value = decode_kotlin_string(source[quote + 1 : end - 1])
    if value is None:
        return None
    return value, quote, end


def _walk(source: str) -> Iterator[tuple[int, str, int]]:
    """Yield ``(start, identifier, index_after_identifier)`` for every code identifier.

    Comments, string bodies and triple-quoted strings are skipped, so an
    identifier that only exists inside a comment or a literal is never yielded.
    """
    index = 0
    state = "code"
    while index < len(source):
        if state == "line_comment":
            if source[index] == "\n":
                state = "code"
            index += 1
            continue
        if state == "block_comment":
            if source.startswith("*/", index):
                state = "code"
                index += 2
            else:
                index += 1
            continue
        if state == "string":
            if source[index] == "\\":
                index += 2
            elif source[index] == '"':
                state = "code"
                index += 1
            else:
                index += 1
            continue
        if state == "raw_string":
            if source.startswith('"""', index):
                state = "code"
                index += 3
            else:
                index += 1
            continue
        if source.startswith("//", index):
            state = "line_comment"
            index += 2
            continue
        if source.startswith("/*", index):
            state = "block_comment"
            index += 2
            continue
        if source.startswith('"""', index):
            state = "raw_string"
            index += 3
            continue
        character = source[index]
        if character == '"':
            state = "string"
            index += 1
            continue
        if is_identifier_start(character):
            start = index
            index += 1
            while index < len(source) and is_identifier_part(source[index]):
                index += 1
            yield start, source[start:index], index
            continue
        index += 1


def _boundary_ok(source: str, start: int) -> bool:
    """True when the identifier at ``start`` is not part of a longer name."""
    return start == 0 or not is_identifier_part(source[start - 1])


def _named_argument_at(source: str, index: int, names: set[str]) -> str | None:
    """Return the argument name written at ``index`` when it is in ``names``."""
    for name in names:
        if not source.startswith(name, index):
            continue
        after = index + len(name)
        if after < len(source) and is_identifier_part(source[after]):
            continue
        return name
    return None


def first_argument_strings(
    source: str,
    callees: Iterable[str] | None = None,
    named_arguments: Iterable[str] = (),
) -> Iterator[StringArgument]:
    """Yield literals used as the first argument of a call.

    ``callees`` optionally limits the scan to those identifiers; when omitted every
    call is considered and the callee name is reported on each result.  A named
    argument from ``named_arguments`` is accepted in the first-argument position,
    matching ``Text(text = "Save")``.
    """
    wanted = set(callees) if callees is not None else None
    named = set(named_arguments)
    for start, name, after in _walk(source):
        if wanted is not None and name not in wanted:
            continue
        if not _boundary_ok(source, start):
            continue
        open_paren = skip_space(source, after)
        if open_paren >= len(source) or source[open_paren] != "(":
            continue
        argument_name: str | None = None
        quote = skip_space(source, open_paren + 1)
        if quote < len(source) and source[quote] != '"':
            argument_name = _named_argument_at(source, quote, named)
            if argument_name is None:
                continue
            equals = skip_space(source, quote + len(argument_name))
            if equals >= len(source) or source[equals] != "=":
                continue
            quote = skip_space(source, equals + 1)
        if quote >= len(source) or source[quote] != '"':
            continue
        literal = _literal_at(source, quote)
        if literal is None:
            continue
        value, literal_start, literal_end = literal
        yield StringArgument(
            value=value,
            callee=name,
            argument=argument_name,
            start=literal_start,
            end=literal_end,
            line=line_number(source, literal_start),
        )


def named_argument_strings(source: str, arguments: Iterable[str]) -> Iterator[StringArgument]:
    """Yield literals assigned to one of ``arguments`` (``title = "Save"``)."""
    wanted = set(arguments)
    for start, name, after in _walk(source):
        if name not in wanted:
            continue
        if not _boundary_ok(source, start):
            continue
        equals = skip_space(source, after)
        if equals >= len(source) or source[equals] != "=":
            continue
        # `==` is a comparison, not an argument.
        if equals + 1 < len(source) and source[equals + 1] == "=":
            continue
        quote = skip_space(source, equals + 1)
        if quote >= len(source) or source[quote] != '"':
            continue
        literal = _literal_at(source, quote)
        if literal is None:
            continue
        value, literal_start, literal_end = literal
        yield StringArgument(
            value=value,
            callee=None,
            argument=name,
            start=literal_start,
            end=literal_end,
            line=line_number(source, literal_start),
        )
