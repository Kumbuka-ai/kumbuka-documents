<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# Canonical forms of the values of declared fields

The shared table of canonical forms (DEC-0060 C6): for each row, the value of
a field of the type and the cardinality named, sent on the wire as the input
column gives it, has the canonical form of the last column, byte for byte. A
cell in backticks is the literal JSON text; a cell in words names its
characters by their code points; `hex` names the bytes of the canonical form
in UTF-8. The table is the same for every service of the platform; row 22 is
a value of the table, no address of this service. Row 16 shows that the
canonical form normalises a text to NFC, while the stored and the answered
text stay as sent. `adapter.payload.CanonicalFormTableTest` reads every row of it.

| No | Type | many | Input (JSON) | Canonical |
|---|---|---|---|---|
| 1 | boolean | no | `true` | `true` |
| 2 | boolean | no | `false` | `false` |
| 3 | number | no | `0` | `"0"` |
| 4 | number | no | `-0` | `"0"` |
| 5 | number | no | `-0.0` | `"0"` |
| 6 | number | no | `0.1` | `"0.1"` |
| 7 | number | no | `1.50` | `"1.5"` |
| 8 | number | no | `100` | `"100"` |
| 9 | number | no | `1e3` | `"1000"` |
| 10 | number | no | `2.5E-3` | `"0.0025"` |
| 11 | number | no | `-12.3400` | `"-12.34"` |
| 12 | number | no | `123456789012345678901234567890` | `"123456789012345678901234567890"` |
| 13 | number | no | `0.123456789012345678901234567890` | `"0.12345678901234567890123456789"` |
| 14 | date | no | `"2026-12-10"` | `"2026-12-10"` |
| 15 | text | no | `"plain"` | `"plain"` |
| 16 | text | no | `e` followed by U+0301 (two code points) | hex `22 c3 a9 22` |
| 17 | text | no | U+00E9 (one code point) | hex `22 c3 a9 22` |
| 18 | text | no | `"a\"b\\c/d"` | `"a\"b\\c/d"` |
| 19 | text | no | `"line\nnext\ttab\u0001"` | `"line\nnext\ttab\u0001"` |
| 20 | text | no | U+1F600 (one code point outside the basic plane) | hex `22 f0 9f 98 80 22` |
| 21 | choice | no | `"high"` | `"high"` |
| 22 | ref | no | `"document://acme/report/7"` | `"document://acme/report/7"` |
| 23 | secret_ref | no | `"vault:prod/db.password"` | `"vault:prod/db.password"` |
| 24 | text | yes | `["b","a"]` | `["b","a"]` |
| 25 | number | yes | `[1.0, 0.10, -0]` | `["1","0.1","0"]` |
| 26 | choice | yes | `[]` | `[]` |
| 27 | datetime | no | `"2026-12-20T10:18:00+01:00"` | `"2026-12-20T09:18:00.000Z"` |
| 28 | datetime | no | `"2026-12-20T09:18:00Z"` | `"2026-12-20T09:18:00.000Z"` |
| 29 | datetime | no | `"2026-12-20t09:18:00.5z"` | `"2026-12-20T09:18:00.500Z"` |
| 30 | time | no | `"12:00:00"` | `"12:00:00.000"` |
| 31 | time | no | `"12:00:00.5"` | `"12:00:00.500"` |
| 32 | duration | no | `"PT90M"` | `"5400000"` |
| 33 | duration | no | `"PT1H30M"` | `"5400000"` |
| 34 | duration | no | `"P1DT0.5S"` | `"86400500"` |
| 35 | duration | no | `"PT0S"` | `"0"` |
| 36 | datetime | yes | `["2026-01-01T00:00:00Z","2025-12-31T23:59:59.999-01:00"]` | `["2026-01-01T00:00:00.000Z","2026-01-01T00:59:59.999Z"]` |
| 37 | duration | yes | `["PT1S","PT0.001S"]` | `["1000","1"]` |
