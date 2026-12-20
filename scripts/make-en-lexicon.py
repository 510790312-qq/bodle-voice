#!/usr/bin/env python3
"""Append English word->IPA entries to the ZipVoice lexicon.

sherpa-onnx >= 2.0 ignores --zipvoice-data-dir (espeak-ng), so
English text only synthesizes when the lexicon itself contains
English words mapped to IPA tokens (the shipped lexicon is
Chinese-only, which made English scripts collapse to ~0.3s of
noise). Source: CMUdict (ARPAbet), converted to the IPA token
inventory in tokens.txt. Usage:
  make-en-lexicon.py cmudict.dict lexicon.txt
Idempotent: does nothing when English entries are already present.
"""
import re
import sys

MAP = {
    'AA': 'ɑ', 'AE': 'æ', 'AO': 'ɔ', 'AW': 'aʊ', 'AY': 'aɪ', 'B': 'b',
    'CH': 'tʃ', 'D': 'd', 'DH': 'ð', 'EH': 'ɛ', 'EY': 'eɪ', 'F': 'f',
    'G': 'ɡ', 'HH': 'h', 'IH': 'ɪ', 'IY': 'i', 'JH': 'dʒ', 'K': 'k',
    'L': 'l', 'M': 'm', 'N': 'n', 'NG': 'ŋ', 'OW': 'oʊ', 'OY': 'ɔɪ',
    'P': 'p', 'R': 'ɹ', 'S': 's', 'SH': 'ʃ', 'T': 't', 'TH': 'θ',
    'UH': 'ʊ', 'UW': 'u', 'V': 'v', 'W': 'w', 'Y': 'j', 'Z': 'z',
    'ZH': 'ʒ',
}


def main() -> None:
    cmudict_path, lexicon_path = sys.argv[1], sys.argv[2]
    with open(lexicon_path, encoding='utf-8') as f:
        if '\nhello h ə l ' in f.read():
            print('english lexicon already present, skipping')
            return
    seen = {}
    with open(cmudict_path, encoding='utf-8') as f:
        for line in f:
            parts = line.strip().split()
            if len(parts) < 2:
                continue
            word = re.sub(r'\(\d+\)$', '', parts[0].lower())
            if not re.fullmatch(r"[a-z][a-z'\-]*", word) or word in seen:
                continue
            toks = []
            for ph in parts[1:]:
                m = re.fullmatch(r'([A-Z]+)([012])?', ph)
                if not m:
                    toks = None
                    break
                base, stress = m.group(1), m.group(2)
                if base == 'AH':
                    ipa = 'ə' if stress == '0' else 'ʌ'
                elif base == 'ER':
                    ipa = 'ɚ'
                elif base in MAP:
                    ipa = MAP[base]
                else:
                    toks = None
                    break
                if stress == '1':
                    toks.append('ˈ')
                elif stress == '2':
                    toks.append('ˌ')
                toks.append(ipa)
            if toks:
                seen[word] = ' '.join(toks)
    with open(lexicon_path, 'a', encoding='utf-8') as f:
        for word in sorted(seen):
            f.write(f"{word} {seen[word]}\n")
    print(f'appended {len(seen)} english entries')


if __name__ == '__main__':
    main()
