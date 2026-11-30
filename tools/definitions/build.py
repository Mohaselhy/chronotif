#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""
Builds the dictionary Search downloads for Definitions (ADR 0026) from Open English WordNet.

    python3 -I tools/definitions/build.py english-wordnet-2025.xml.gz out/

Writes out/definitions-oewn-2025.db.gz and prints its size and SHA-256, which go into
Definitions.kt together. The input is the WN-LMF release from
https://github.com/globalwordnet/english-wordnet/releases (CC BY 4.0).

The database holds only what the card shows: each word's parts of speech, pronunciation and
senses in WordNet's order, each sense's definition and first example, and the irregular forms
(geese, ran) that lead to a word. Words are keyed by Definitions.key: lowercase, one space between
words, a plain apostrophe.
"""
import gzip
import hashlib
import os
import re
import sqlite3
import sys
import xml.etree.ElementTree as ET

# Bumped when the schema changes; the app refuses a file whose version it doesn't know.
SCHEMA = 1


def key(text):
    # Must match app.chronotif.core.Definitions.key.
    text = text.replace("’", "'").replace("‘", "'")
    return re.sub(r"\s+", " ", text.strip()).lower()


def main(src, out_dir):
    os.makedirs(out_dir, exist_ok=True)
    version = None
    # (key, word, pos) -> [ipa, [synset ids]]
    lemmas = {}
    forms = set()
    synsets = {}
    # WordNet's satellite adjectives are adjectives to a reader.
    pos_of = {"s": "a"}

    with gzip.open(src, "rb") as f:
        for _, el in ET.iterparse(f, events=("end",)):
            tag = el.tag
            if tag == "Lexicon":
                version = el.get("id") + "-" + el.get("version")
            elif tag == "LexicalEntry":
                lemma = el.find("Lemma")
                word = lemma.get("writtenForm")
                pos = pos_of.get(lemma.get("partOfSpeech"), lemma.get("partOfSpeech"))
                # The US pronunciation first, as the card is in US English like WordNet.
                ipa = None
                for p in lemma.findall("Pronunciation"):
                    if p.get("variety") in (None, "US") and ipa is None or p.get("variety") == "US":
                        ipa = p.text
                entry = lemmas.setdefault((key(word), word, pos), [ipa, []])
                if entry[0] is None:
                    entry[0] = ipa
                entry[1].extend(s.get("synset") for s in el.findall("Sense"))
                for form in el.findall("Form"):
                    if key(form.get("writtenForm")) != key(word):
                        forms.add((key(form.get("writtenForm")), key(word)))
                el.clear()
            elif tag == "Synset":
                d = el.find("Definition")
                ex = el.find("Example")
                synsets[el.get("id")] = (d.text if d is not None else "", ex.text if ex is not None else None)
                el.clear()

    ids = {sid: i for i, sid in enumerate(sorted(synsets), start=1)}
    name = f"definitions-{version}"
    db_path = os.path.join(out_dir, name + ".db")
    if os.path.exists(db_path):
        os.remove(db_path)
    db = sqlite3.connect(db_path)
    db.executescript(
        """
        PRAGMA page_size = 4096;
        CREATE TABLE meta (name TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
        CREATE TABLE word (
            key TEXT NOT NULL, word TEXT NOT NULL, pos TEXT NOT NULL, ipa TEXT,
            senses TEXT NOT NULL,
            PRIMARY KEY (key, word, pos)
        ) WITHOUT ROWID;
        CREATE TABLE form (form TEXT NOT NULL, key TEXT NOT NULL, PRIMARY KEY (form, key)) WITHOUT ROWID;
        CREATE TABLE synset (id INTEGER PRIMARY KEY, definition TEXT NOT NULL, example TEXT);
        """
    )
    db.executemany("INSERT INTO meta VALUES (?, ?)", [
        ("schema", str(SCHEMA)),
        ("version", version),
        ("source", "Open English WordNet 2025, CC BY 4.0, https://en-word.net"),
    ])
    db.executemany(
        "INSERT INTO word VALUES (?, ?, ?, ?, ?)",
        ((k, w, p, ipa, ",".join(str(ids[s]) for s in dict.fromkeys(senses)))
         for (k, w, p), (ipa, senses) in sorted(lemmas.items())),
    )
    db.executemany("INSERT INTO form VALUES (?, ?)", sorted(forms))
    db.executemany("INSERT INTO synset VALUES (?, ?, ?)",
                   ((ids[s], d, ex) for s, (d, ex) in synsets.items()))
    db.commit()
    db.execute("VACUUM")
    db.close()

    gz_path = db_path + ".gz"
    with open(db_path, "rb") as fin, gzip.GzipFile(gz_path, "wb", compresslevel=9, mtime=0) as fout:
        fout.write(fin.read())
    with open(gz_path, "rb") as f:
        sha = hashlib.sha256(f.read()).hexdigest()
    print(f"version  {version}")
    print(f"words    {len(lemmas)}  forms {len(forms)}  synsets {len(synsets)}")
    print(f"db       {os.path.getsize(db_path)} bytes")
    print(f"gz       {os.path.getsize(gz_path)} bytes  {gz_path}")
    print(f"sha256   {sha}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
