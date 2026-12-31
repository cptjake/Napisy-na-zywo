# VOSK-Powered-Live-Subtitle-V3
ANDROID APP that can RECOGNIZE ANY LIVE AUDIO/VIDEO STREAMING (using free VOSK Speech Recognition API) then TRANSLATE it (using unofficial ONLINE Google Translate API) and display them as SUBTITLES.

This is modified version of my previous app https://github.com/botbahlul/VOSK-Powered-LIVE-SUBTITLE-V2 (on the TRANSLATION METHODE).

In my opinion this translate methode gives a better accuracy, and also it has more languages support compared to MLKIT Translate API.

Check my other SPEECH RECOGNITIION + TRANSLATE PROJECTS https://github.com/botbahlul?tab=repositories

Buy me coffee : https://sociabuzz.com/botbahlul/tribe

## Live captions saved to a file

The start screen shows live captions of the audio playing on the phone (Android 10+) in a floating window, like Google Live Captions, and saves every session to `Download/Napisy` as a Word document or plain text. Apps can block audio capture; for those, use the microphone as the source. On 64-bit ARM phones the live captions come from [TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0, about 32 MB per language pack), which adds punctuation; a checkbox switches back to VOSK. Its JNI library is built by `native/build.sh`, and it uses [Silero VAD](https://github.com/snakers4/silero-vad) (MIT). On phones with at least 6 GB of memory, an optional second pass after recording adds punctuation, headings, lists, paragraphs and dialogue, using [NVIDIA Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) (CC BY 4.0, 490 MB download) through [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0). The original translation mode is still available from the button at the bottom of the screen.
