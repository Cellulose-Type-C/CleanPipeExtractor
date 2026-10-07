# Remote config of the YouTube service

`youtube.json` holds values of the YouTube service which YouTube makes outdated, and which the
application can fetch and hand to the extractor, so that following YouTube means publishing this
file instead of releasing an application. The file as it is in this repository describes the
values built into the extractor, so applying it changes nothing: a test checks that they stay the
same.

The extractor does not download it. The application does, and passes the text to
`YoutubeService.applyRemoteConfig(String)`. See `YoutubeRemoteConfig` for what each field means.

## When YouTube refuses a client

YouTube answers with an error saying the app is outdated, or with something like HTTP 400 or a
playability status of `UNPLAYABLE`, for a client whose version it no longer accepts. To fix it:

1. Find the current version of the official app, and the device it claims to run on. For the
   iOS and visionOS apps this is on the App Store page of the app, for Android on its package page.
   The yt-dlp project keeps track of them in `yt_dlp/extractor/youtube/_base.py`.
2. Change `clientVersion` (and `osVersion` / `deviceModel` if needed) of the client. The
   `User-Agent` is built from them, or set `userAgent` to use another one.
3. **Increase `revision`.** A document which is not newer than the one in use is ignored.
4. Publish the file, and check the result on a device before the change reaches everyone, as a
   wrong value is not fixed by the next release of the application but by another revision.

A client which YouTube broke altogether is switched off by leaving it out of `player.chain`.
The clients which take an account (`WEB_EMBEDDED_PLAYER` and `TVHTML5`), which are only asked for a
signed in user after the others refused a video, are listed in `player.accountChain`, which can be
empty to not use them at all.
`"muxedFormats": false` stops using only its streams with video and audio in one.

## Safety

The extractor rejects the whole document if any value is not valid, so a typo keeps the previous
values. Only version numbers, names of devices, a `User-Agent` of printable ASCII and the list of
clients can be set: there is no code and no address in it. The document is not signed, so serve
it over HTTPS from a place only you can write to.
