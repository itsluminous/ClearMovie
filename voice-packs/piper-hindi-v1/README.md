# ClearMovie Piper Hindi voices, version 1

An add-on to the voice pack in `../v1/`: two more Hindi voices, "Piper, Hindi,
male" and "Piper, Hindi, female". They say Hindi only. The app downloads this
folder's file when one of them is chosen in a voice list, or from Settings >
Storage > Piper Hindi voices, and works without the internet once it is added.
They need the voice pack's engine for the phone's processor (`../v1/`), not its
voices file. English words in Hindi text are said with these voices' sounds:
through the voice pack's English dictionary when its voices file is on the
phone, otherwise by spelling rules.

**For non-commercial use only.** These two voices are licensed under
[CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/), not
under the app's Apache-2.0 licence. See [Licence](#licence).

## Files

| File | What it is |
| --- | --- |
| `voices-piper-hindi.zip` | The two Piper voices (int8), their phoneme list, model cards, `LICENSE.txt` and `NOTICE.txt`, all in `tts-piper/` |
| `manifest.json` | The file's size, unzipped size, number of entries and SHA-256 |

`voices-piper-hindi.zip` is 26,816,834 bytes and unzips to 37,175,008 bytes
(SHA-256 `deb203998c271c426c4a737e8750bebbd86cc366982736b243401a486b26cec3`).
Inside it:

| Entry | Bytes | From |
| --- | --- | --- |
| `tts-piper/hi_IN-pratham-medium.onnx` | 18,575,696 | the male voice, int8 (SHA-256 `f68a397ec0b85760df73c1c956982dcc208ac486e45d01c29d6e6d57e1f6564a`) |
| `tts-piper/hi_IN-priyamvada-medium.onnx` | 18,575,703 | the female voice, int8 (SHA-256 `93aef1b4aa0cff46afd1eb39c44248e464f8c85c28b9fc463131fbf2da4bf344`) |
| `tts-piper/tokens.txt` | 940 | the phonemes both voices read (SHA-256 `ef3a7e4a8d1af0c9d4dc45aaae1a6242ebe24a7ed6f3d025a49eb29682784c6d`) |
| `tts-piper/MODEL_CARD-pratham.txt`, `MODEL_CARD-priyamvada.txt` | 304, 307 | rhasspy's model cards, unchanged |
| `tts-piper/LICENSE.txt` | 20,850 | the CC BY-NC-SA 4.0 legal code |
| `tts-piper/NOTICE.txt` | 1,208 | attribution and the changes made |

The app checks the file against the manifest it carries (its size and SHA-256)
before it unzips anything. The file does not use Git LFS. A pack that changes
gets a new folder (`piper-hindi-v2`), so this file never changes.

## Where the files come from

- The two voices are rhasspy's Piper voices `hi/hi_IN/pratham/medium` and
  `hi/hi_IN/priyamvada/medium` in
  [rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices). Their
  `MODEL_CARD` and `.onnx.json` files there are the same bytes as the ones in
  the archives below (Hugging Face git ids `e562afe8` and `1633bac3` for
  pratham, `f4bfdeb3` and `4e876ec4` for priyamvada), and `tokens.txt` is their
  `phoneme_id_map`.
- The int8 models are k2-fsa's conversion of them in the
  [sherpa-onnx `tts-models` release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models):
  `vits-piper-hi_IN-pratham-medium-int8.tar.bz2` (SHA-256
  `20f568c56207c13b9a0d9478aec8b7d1449122e618aeebc7211f6abc942b58b7`) and
  `vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2` (SHA-256
  `2997c7bbc211e524af83dfdffe7712942f10bd76c079a526af2e09d1f36a92f2`), each
  matching the digest GitHub publishes for it. The `.onnx` files and
  `tokens.txt` are copied out of them unchanged; their `espeak-ng-data` is left
  out, because the app makes the phonemes itself.

## Licence

The voices are licensed under the Creative Commons
Attribution-NonCommercial-ShareAlike 4.0 International licence
([CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/)); the
full text is `tts-piper/LICENSE.txt` in the zip and
`app/src/main/assets/licenses/CC-BY-NC-SA-4.0-piper-hindi.txt` in the app.

- **Attribution:** voices trained by [PravalX](https://github.com/PravalX) on
  the [AI4Bharat IndicNLP corpus](https://github.com/AI4Bharat/indicnlp_corpus),
  published in [rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices).
- **Changes:** quantized to int8, with sherpa-onnx metadata, by
  [k2-fsa](https://github.com/k2-fsa/sherpa-onnx); repackaged here as described
  above.
- **NonCommercial:** they may be used for non-commercial purposes only.
- **ShareAlike:** these files, and any adaptation of them, are shared under the
  same licence.
- **No warranties** are given.

Both model cards say the same, apart from the voice's name (pratham's, verbatim):

```
# Model card for pratham (medium)

* Language: hi_IN (Hindi, India)
* Speakers: 1
* Quality: medium
* Samplerate: 22,050Hz

## Dataset

* License: http://creativecommons.org/licenses/by-nc-sa/4.0/

## Training

Dataset: https://github.com/AI4Bharat/indicnlp_corpus
Trained by: https://github.com/PravalX
```

The rest of ClearMovie, and the rest of the voice pack, keep their own
licences. The words and recordings never leave the phone.
