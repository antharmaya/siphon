# Open posts: reading a post through the standard its site already speaks

Many sites publish the same few open formats. One reader per format covers every site that speaks it, with no
list of sites to keep. This is siphon's own code, on the engine (`src/siphon/resolve/openpost.py`) and on the
phone (`android/.../engine/open/`), held to the same cases in `tests/shared/open_posts.json`.

## What it reads

| Format | Found by | Covers |
|---|---|---|
| ActivityPub | the page's `rel="alternate" type="application/activity+json"` link | Mastodon, Pixelfed, Misskey, Pleroma, GoToSocial and others |
| Mastodon client API | the same page, when its server only gives ActivityPub to servers that sign | Mastodon and what copies its API |
| AT Protocol | the page's `at://` link, or a `/profile/<who>/post/<id>` address | Bluesky and other AT Protocol apps |
| MediaWiki API | the page's `rel="EditURI"` link | Wikimedia Commons, Wikipedia, any wiki on MediaWiki: a file, or a category of files |
| IIIF Presentation 2 and 3 | the link is a manifest, or the page links to one | Libraries, museums and archives: every page of a book at full size |
| oEmbed `photo` | the page's oEmbed link | Photo sites that describe their picture this way |

## Rules

- It asks as a visitor, always: no sign-in is sent. A post that needs one is left to the next step.
- Everything a site sends is read as data: capped in size, parsed, never run. An address on a more local
  network than the page is dropped.
- A post that is only a video goes on to the video engine, except where the file itself is published.
- Nothing recognised means nothing said: the next step of the chain takes over.

## Written from

Public specifications and permissively licensed schemas only. No other downloader's source was read for it.

| Part | Source |
|---|---|
| Finding ActivityPub from a page | [ActivityPub HTML discovery](https://swicg.github.io/activitypub-html-discovery), W3C SWICG |
| Attachments | [Activity Streams 2.0 vocabulary](https://www.w3.org/TR/activitystreams-vocabulary/), [Mastodon: ActivityPub](https://docs.joinmastodon.org/spec/activitypub/) |
| Mastodon statuses | [MediaAttachment](https://docs.joinmastodon.org/entities/MediaAttachment/), [statuses](https://docs.joinmastodon.org/methods/statuses/) |
| AT Protocol posts | the lexicons in `@atproto/api` 0.34.2 (MIT), [API hosts](https://bsky.network/docs/api-directory) |
| MediaWiki | the API's own help pages for `imageinfo` and `categorymembers` |
| IIIF | [Presentation 3.0](https://iiif.io/api/presentation/3.0/), [2.1](https://iiif.io/api/presentation/2.1/), [Image 3.0](https://iiif.io/api/image/3.0/) |
| oEmbed | [oembed.com](https://oembed.com/) |

## Files

New: `src/siphon/resolve/openpost.py`, `src/siphon/resolve/markup.py`, `android/.../engine/open/*.kt`,
`tests/shared/open_posts.json`, `tests/test_open_posts.py`, `OpenPostsTest.kt`.
Changed, a few lines each: `resolve/__init__.py`, `download/__init__.py`, `models.py`, `cli.py`,
`LocalDownloader.kt`, `Picks.kt`.
