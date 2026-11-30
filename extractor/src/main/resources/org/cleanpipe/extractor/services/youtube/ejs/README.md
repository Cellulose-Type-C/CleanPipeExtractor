# Challenge solver scripts

`lib.min.js` and `core.min.js` are the challenge solver of the [yt-dlp/ejs](https://github.com/yt-dlp/ejs)
project, version 0.8.0 (the `yt_dlp_ejs` package), with `core.min.js` additionally preserving top-level
two-argument inheritance calls (e.g. `g.z(Sub, Base)`) needed by newer YouTube players such as `b485e332`.
They find, in the syntax
tree of the JavaScript player of YouTube, the functions which scramble the `signatureCipher` and the
`n` parameter of streaming URLs, and run them.

- `lib.min.js` bundles the parser meriyah (ISC) and the code generator astring (MIT), whose
  licenses are in its header. The rest is under the Unlicense.
- `core.min.js` is the solver itself.

They are run, one after the other, followed by a call of `jsc()`, by the `YoutubeJavaScriptRuntime`
which the application provides. See `YoutubeChallengeSolver`.

## Updating

When YouTube changes its player so that the solver fails ("unexpected structure", "Failed to extract
n function"), update to the latest release of yt-dlp/ejs: take `yt.solver.lib.min.js` and
`yt.solver.core.min.js` from `https://github.com/yt-dlp/ejs/releases` (or from the Python package
`yt-dlp-ejs`), and replace these files. `YoutubeChallengeSolverRealPlayerTest` checks them against a
real player, and `src/test/resources/youtube/players` can get a newer one.
