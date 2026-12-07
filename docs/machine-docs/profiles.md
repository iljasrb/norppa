# Profiles, reposts and the writes behind them

This page describes what a profile page is made of, where each part comes from on api-v2, and how a
repost is performed. It describes the code as it is now. Git history holds how the code got here.

## The page and its parts

`ui/screens/ProfileScreen.kt` is a hub. It holds the account header, a compact chart of what the
account is best known for, one card per collection, then the description, the links and the accounts
next to it. Every list that can be longer than a screenful has its own page
(`ui/screens/ProfileListScreen.kt`). You reach that page from its card, the way the Library tab works.
The division is deliberate. A profile is one screenful, not a download. A list with its own page can
sort and page independently.

| part | source | notes |
|---|---|---|
| header, counts, description, city | `GET users/{id}` | one request; `description` is the text the account wrote, links and all |
| links | `GET users/{urn}/web-profiles` | keyed by **urn**, not id — `users/1234/web-profiles` answers 400 `Could not parse the 'user urn' param` |
| popular chart | `GET users/{id}/toptracks` | `limit` ≤ 30; drawn as a table row, not a card, so it costs five lines |
| uploads | `GET users/{id}/tracks` | paged by `offset`; the cursor endpoints silently return `[]` for a numeric offset, this one does not |
| albums | `GET users/{id}/albums` | an album is a playlist with `is_album` |
| playlists | `GET users/{id}/playlists_without_albums` | so an album is never listed twice; falls back to `/playlists` minus albums |
| reposts | `GET stream/users/{id}` | see below; there is no reposts collection in api-v2 |
| likes | `GET users/{id}/likes` | `client_id` only, so **any** account's likes are readable, not just your own |
| related artists | `GET users/{id}/relatedartists` | "fans also like" |

`users/{id}/reposts` does not exist (it answers 404), and `tracks/{id}/reposts` does not exist either.
The app reads a profile's reposts out of its **activity stream**. `stream/users/{id}` returns uploads,
`track-repost` entries and `playlist-repost` entries, newest first. The stream is cursored by an
opaque `next_href`. That value is shaped like a date, and you must follow it verbatim.
`MusicRepository.userReposts` filters a page down to the reposts. It keeps following pages while it
has fewer than the number asked for. A page of thirty uploads with two reposts in it is not an
answer. Reposts of playlists and albums live in the same stream. Therefore the repost list holds both
kinds in one order.

## Performing a repost

| action | request | verified |
|---|---|---|
| repost a track | `PUT me/track_reposts/{trackId}` | **204** from the bridge on a signed-in account, ~300 ms; anonymous answers 403 |
| take it back | `DELETE me/track_reposts/{trackId}` | **204**; anonymous answers 401 |
| caption a repost | `PUT me/track_reposts/{trackId}/caption`, body `{"caption": "..."}` | caption is a property of the repost, so it needs the repost to exist first |
| repost a playlist or album | `PUT me/playlist_reposts/{id}` / `DELETE` | route exists; anonymous answers 403 |
| what is already reposted | `GET me/track_reposts/ids` | OAuth; one call answers the whole set |

There is no `me/album_reposts` (404) and no `users/{id}/track_reposts` (404). An album is a playlist,
so it uses `me/playlist_reposts`.

`LibraryRepository.setTrackReposted` writes through `WebBridge` first, then falls back to Retrofit.
Likes and follows do the same, for the same reason. The SoundCloud edge fingerprints plain HTTP
clients and refuses writes from them. The same request made by a real WebView's `fetch()` is allowed.
A refused bridge answer is the edge talking, not the request. Therefore the plain client still gets
its attempt. The button flips before the write lands. It rolls back if both routes refuse.

The bridge sends the WebView's cookies on every call (`xhr.withCredentials`), and a call without them
is not a write: the edge weighs the web session per request. Measured on a playlist edit, cookies left
out: `GET playlists/{id}` **200**, `PUT playlists/{id}` **403**. api-v2 answers that origin with
`access-control-allow-credentials: true`, so the cookies are allowed. Playlist edits go through
`LibraryRepository.playlistRequest` and have no Retrofit fallback, so a refusal there is the whole
failure.

A write is a success only when the server said so. The app confirms the repost by reading it back out
of `stream/users/{id}`. This is the same stream that draws the Reposts card. A filled pill does not
confirm a write.

State is optimistic, plus one bulk read. `GET me/track_reposts/ids` is pulled once per session into
`LibraryRepository.repostedIds`. Therefore a filled button means the repost is on the profile that
this session knows about. Playlists have no such list. `me/playlist_reposts/ids` is not documented
and not probed. Therefore a playlist's repost state is only what this session wrote.

## Where the action lives

- the player's per-track action row: a repeat pill. The pill is filled while the track is reposted and
  spinning while the write is in flight;
- a long-press on the player cover: "Repost" / "Remove repost", and "Repost with a caption…";
- a playlist or album page: a repeat button beside the title. It is offered to whoever owns the
  playlist, because reposting is not editing;
- the Library hub's own header, which opens your profile. This is the way to your own Reposts list.

## Leaving for the site

Every page that corresponds to a page on soundcloud.com carries an **open in browser** button in its
top bar. A playlist or album page also carries **share**. `ui/components/WebActions.kt` builds both
buttons. Both buttons disappear when there is no address; they do not sit there dead. A generated mix
has no permalink, and another account's likes have no public page at all.

| page | opens | why |
|---|---|---|
| profile | `/{permalink}` | `User.pageUrl`, which prefers `permalink_url`; the numeric fallback is `/{id}` |
| profile → Tracks | `/{permalink}/tracks` | public |
| profile → Playlists & albums | `/{permalink}/sets` | public; albums are playlists |
| profile → Reposts | `/{permalink}/reposts` | public |
| profile → Likes | `/you/library` | only your own. The site keeps nobody else's likes public, so another account's tab draws no button |
| playlist / album | its `permalink_url` | shared as the canonical address, opened the same way |
| your likes, your playlists | `/you/library` | the site's library page hosts both, and needs the listener's own session; their browser has it |

The addresses were checked against the site. `/{permalink}/tracks`, `/sets` and `/reposts` answer 200
anonymously. `/you/library` answers 401 to anything without a session, which is the point of it.

## Saying what happened

The app-wide snackbar host is composed *under* the player sheet. Therefore a message raised while the
player is open is painted where nobody can see it. A refused write was therefore indistinguishable
from a dead button. The player carries its own line instead (`RepostNote`). That line distinguishes
two things:

- an **outcome** — "Reposted to your profile", "Repost removed", "SoundCloud refused that" — which
  clears itself after a few seconds;
- a **standing condition** — "Sign in to repost" — which stays until there is a session to write as.
  It takes you to the sign-in screen when tapped. Nothing is sent without a session. A write with no
  account is refused locally, instead of spending a request that can only come back refused.

## What the captures did not contain

`artistprofile.har`, `albumpage.har`, `profileandlikes.har` and `repost.har` are all anonymous
`graph.soundcloud.com/graphql` traffic. They contain `Merchant`, `TippingConfig`,
`UserShopVisibility`, `TrackBuyModule` and `GetActiveCreatorSubscriptionGracePeriod`. None of them
carries the profile payload, the album payload or a repost mutation. None carries a cookie or an
`Authorization` header. The endpoints above were verified by reading api-v2 directly with a public
`client_id` instead. The annotations in the table say which endpoints were verified.
