# Third-party notices

The look of OpenPhone, including its colors, mountain sky, voice shape and several icons, is adapted from
[Opensky](https://github.com/saadkamal/opensky).

MIT License

Copyright (c) 2026 Saad Kamal and Opensky contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Wake phrase

The app does not include these. They are downloaded when "Hey OpenPhone" is turned on; only a short connecting file
(`com/k2fsa/sherpa/onnx/KeywordSpotter.kt`, shortened from sherpa-onnx) is part of the app.

"Hey OpenPhone" is recognised on the phone by [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) with its keyword model
[icefall-kws-zipformer-zh-en-3M-2025-12-20](https://www.modelscope.cn/models/pkufool/icefall-kws-zipformer-zh-en-3M-2025-12-20),
both under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0). The library includes
[ONNX Runtime](https://github.com/microsoft/onnxruntime), Copyright (c) Microsoft Corporation, under the MIT License.

Names other than "OpenPhone" are looked up in a pronunciation list from the same model, which is based on the
[CMU Pronouncing Dictionary](http://www.speech.cs.cmu.edu/cgi-bin/cmudict), Copyright (c) 1993-2015 Carnegie Mellon University.

"Say it all in one go" and "my phone writes it down" download [TinyASR](https://github.com/dkaraush/tinyasr) and one of its models, under the
[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0), and [Silero VAD](https://github.com/snakers4/silero-vad), Copyright (c) 2020-present Silero Team, under the MIT License.

`.github/emulator/sound/en.flac`, only used in tests, is a recording from [LibriSpeech](https://www.openslr.org/12) by Vassil Panayotov and others, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

## Connections

[OkHttp](https://github.com/square/okhttp) and [Okio](https://github.com/square/okio), Copyright Square, Inc., under the
[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
