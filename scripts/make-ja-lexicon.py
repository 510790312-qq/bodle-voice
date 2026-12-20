#!/usr/bin/env python3
"""Append Japanese kana->IPA entries to the ZipVoice lexicon.

ZipVoice is zh/en only. Feeding Japanese as romaji syllables made
each syllable pronounce as an English word (hi=haɪ, te=ti, ba=biːeɪ)
— measured garbled 2026-12-21 on a Kansai-dialect Douyin clone
sample. Instead the app feeds space-separated kana and this script
gives every kana a Japanese IPA reading, using only phonemes common
in zh/en training (ʃ/tʃ/dʒ/f/u/l/ŋ instead of ɕ/tɕ/dʑ/ɸ/ɯ/ɾ/ɴ,
which are in tokens.txt but barely trained). Whisper-ja back-
transcription of the same sentence improved from unrecognisable
(romaji) to partly recognisable (kana IPA); still approximate —
no pitch accent, model has no Japanese training data.
Usage: make-ja-lexicon.py lexicon.txt   (idempotent)
"""
import sys

MORA_IPA = {
    'あ': 'a', 'い': 'i', 'う': 'u', 'え': 'e', 'お': 'o',
    'か': 'k a', 'き': 'k i', 'く': 'k u', 'け': 'k e', 'こ': 'k o',
    'さ': 's a', 'し': 'ʃ i', 'す': 's u', 'せ': 's e', 'そ': 's o',
    'た': 't a', 'ち': 't ʃ i', 'つ': 't s u', 'て': 't e', 'と': 't o',
    'な': 'n a', 'に': 'n i', 'ぬ': 'n u', 'ね': 'n e', 'の': 'n o',
    'は': 'h a', 'ひ': 'h i', 'ふ': 'f u', 'へ': 'h e', 'ほ': 'h o',
    'ま': 'm a', 'み': 'm i', 'む': 'm u', 'め': 'm e', 'も': 'm o',
    'や': 'j a', 'ゆ': 'j u', 'よ': 'j o',
    'ら': 'l a', 'り': 'l i', 'る': 'l u', 'れ': 'l e', 'ろ': 'l o',
    'わ': 'w a', 'を': 'o', 'ん': 'ŋ',
    'が': 'ɡ a', 'ぎ': 'ɡ i', 'ぐ': 'ɡ u', 'げ': 'ɡ e', 'ご': 'ɡ o',
    'ざ': 'z a', 'じ': 'd ʒ i', 'ず': 'z u', 'ぜ': 'z e', 'ぞ': 'z o',
    'だ': 'd a', 'ぢ': 'd ʒ i', 'づ': 'z u', 'で': 'd e', 'ど': 'd o',
    'ば': 'b a', 'び': 'b i', 'ぶ': 'b u', 'べ': 'b e', 'ぼ': 'b o',
    'ぱ': 'p a', 'ぴ': 'p i', 'ぷ': 'p u', 'ぺ': 'p e', 'ぽ': 'p o',
    'ぁ': 'a', 'ぃ': 'i', 'ぅ': 'u', 'ぇ': 'e', 'ぉ': 'o',
    'ゃ': 'j a', 'ゅ': 'j u', 'ょ': 'j o', 'ゎ': 'w a',
    'きゃ': 'k j a', 'きゅ': 'k j u', 'きょ': 'k j o',
    'しゃ': 'ʃ a', 'しゅ': 'ʃ u', 'しょ': 'ʃ o',
    'ちゃ': 't ʃ a', 'ちゅ': 't ʃ u', 'ちょ': 't ʃ o',
    'にゃ': 'n j a', 'にゅ': 'n j u', 'にょ': 'n j o',
    'ひゃ': 'h j a', 'ひゅ': 'h j u', 'ひょ': 'h j o',
    'みゃ': 'm j a', 'みゅ': 'm j u', 'みょ': 'm j o',
    'りゃ': 'l j a', 'りゅ': 'l j u', 'りょ': 'l j o',
    'ぎゃ': 'ɡ j a', 'ぎゅ': 'ɡ j u', 'ぎょ': 'ɡ j o',
    'じゃ': 'd ʒ a', 'じゅ': 'd ʒ u', 'じょ': 'd ʒ o',
    'びゃ': 'b j a', 'びゅ': 'b j u', 'びょ': 'b j o',
    'ぴゃ': 'p j a', 'ぴゅ': 'p j u', 'ぴょ': 'p j o',
}


def main() -> None:
    path = sys.argv[1]
    with open(path, encoding='utf-8') as f:
        content = f.read()
    if '\nか k a\n' in content:
        print('japanese lexicon already present, skipping')
        return
    with open(path, 'a', encoding='utf-8') as f:
        if not content.endswith('\n'):
            f.write('\n')
        for kana, ipa in MORA_IPA.items():
            f.write(f'{kana} {ipa}\n')
            kata = ''.join(
                chr(ord(c) + 0x60) if 'ぁ' <= c <= 'ゖ' else c
                for c in kana)
            if kata != kana:
                f.write(f'{kata} {ipa}\n')
    print('japanese lexicon appended')


if __name__ == '__main__':
    main()
