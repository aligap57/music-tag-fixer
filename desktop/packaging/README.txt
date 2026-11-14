This folder is bundled into the macOS app (Contents/Resources).

The ffmpeg binary for Apple Silicon is downloaded at package time from
https://github.com/eugeneware/ffmpeg-static/releases/tag/b6.1.1
(macOS builds by Helmut K. C. Tessarek) and is not committed to git.

The desktop app runs ffmpeg as a separate process to decode mp3 / m4a / flac
to PCM for Shazam fingerprints. It is not linked into the JVM code.
