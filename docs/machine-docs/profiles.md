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
| repost a track | `PUT me/track_reposts/{trackId}` | a create, so it is subject to the edge check below; anonymous answers 403 |
| take it back | `DELETE me/track_reposts/{trackId}` | **204** — deletes are served without a check; anonymous answers 401 |
| caption a repost | `PUT me/track_reposts/{trackId}/caption`, body `{"caption": "..."}` | caption is a property of the repost, so it needs the repost to exist first |
| repost a playlist or album | `PUT me/playlist_reposts/{id}` / `DELETE` | route exists; anonymous answers 403 |
| what is already reposted | `GET me/track_reposts/ids` | OAuth; one call answers the whole set |

There is no `me/album_reposts` (404) and no `users/{id}/track_reposts` (404). An album is a playlist,
so it uses `me/playlist_reposts`.

## Which route a write takes, and why

Writes are a ladder: cheapest client first, the edge's check last. The order is about cost, because the
edge's answer is the same for every client while this network is in challenge state.

| route | `GET` / `DELETE` | like / repost (`PUT`, `POST graph`) | playlist edit (`PUT playlists/{id}`) |
|---|---|---|---|
| plain HTTP client | **200 / 204** | **403** + captcha URL | **403** + captcha URL |
| WebView bridge | **200 / 204** | **403** + captcha URL | **403** + captcha URL |
| `graph.soundcloud.com` mutation | — | **403** + captcha URL | — (no mutation exists) |

Measured on 2026-12-08 from one signed-in account, twice each, inside the bridge page itself over CDP as
well as from a plain client:

- **Reads and deletes are served.** Nothing about them needs a check.
- **Every create is refused** — a like, a repost, a playlist edit — and the refusal body is
  `{"url": "https://geo.captcha-delivery.com/captcha/?…"}`, with `x-datadome: protected` and `x-dd-b: 1`.
- The refusal is **not** about our headers, our engine, or a stale cookie. Wiping every cookie and all
  storage and reloading produced the same refusal with the *same* `initialCid`. A desktop Chrome user
  agent on `https://soundcloud.com` produced it. Supplying `x-datadome-clientid` by hand produced it. A
  plain curl on the same network produced it, with the same `initialCid`. DataDome computes one client
  identity for this network and decides against it before our code matters.
- The same check loaded **top level** and **framed** renders DataDome's "you have been blocked" page for
  this client, naming the network's IP. In a real desktop browser on the same network the same moment
  offers a **solvable captcha** — answered once, the write lands. That difference is the whole problem:
  an Android WebView is scored as a bot, a desktop browser is asked to prove itself.
- **A like and a repost are GraphQL mutations** (`ToggleTrackLike`, `ToggleTrackRepost`, captured verbatim
  in `ReactionGraph`), not api-v2 writes — the player's own route. **Playlist edits have no mutation
  at all**: the player's playlist model saves through `playlistUpdate` / `playlistCreate`, both api-v2
  `PUT`/`POST` (checked in the player's bundle, `55-*.js`). So there is nothing to switch playlists to.

What the app does about it:

1. A reaction goes to `graph.soundcloud.com` first, then api-v2's `PUT`, then the WebView.
2. A playlist edit goes to the plain client first, then the WebView.
3. A refusal that carries a captcha URL hands over to `ChallengeGate`, which shows the check in one sheet
   (`ui/ChallengeSheet.kt`), loads it **top level** — framed, the edge answers with its block page
   instead of the widget — waits for the cookie the answer earns, applies it domain-wide
   (`.soundcloud.com`, so api-v2 and graph see it too) and to the stored session, reloads the bridge page
   and repeats the write once.
4. There is **one attempt per rung**. Retrying a refusal on a timer spends another refusal and deepens
   the block; the earlier 2 s / 8 s / 20 s ladder was removed for that reason.
5. Every write resolves. `WebBridge.request` used to take `callMutex` and then call `attempt`, which takes
   the same non-reentrant mutex: every bridge write parked on itself and never answered, which is exactly
   "the button does nothing". Fixed; a refused write now returns in ~2 s.
6. When the check turns out to be the block page rather than a captcha, the sheet says so, closes, and the
   app shows one line — writes cannot be saved from this network until the edge lifts it — instead of a
   button that silently fails. That call is made on structure, not wording (`EdgePageSignals`): both of
   the edge's templates carry the same support form (`data-dd-captcha-contact-form`, `#show-human-auth`),
   so the form only says "this is an edge template"; what separates them is whether the page offers
   **something to answer** — an `iframe`, `[role=slider]`, `[class*=captcha__slider]`, `[id*=ddv1]`, or the
   `ct.captcha-delivery.com` bundle loading. Nothing to answer, on one of those templates, still showing
   that shape after a 2.5 s settle window, is a block. Anything else — still loading, an unfamiliar or
   translated template — is `UNDECIDED` and the check stays on screen, because withdrawing it on a guess
   would deny the person the one thing that unblocks them. Validated against the captured block page
   (`data-dd-captcha-contact-form` present, no `iframe`, no `[role=slider]`) and covered by
   `EdgePageSignalsTest`.

`datadome` is never sent by the plain client (`AuthInterceptor.withoutEdgeToken`). It is minted for the
client that earned it, and a plain call presenting it is a client wearing someone else's token.

A write is a success only when the server said so. The app confirms the repost by reading it back out of
`stream/users/{id}`. A filled pill does not confirm a write.

State is optimistic, plus one bulk read. `GET me/track_reposts/ids` is pulled once per session into
`LibraryRepository.repostedIds`. Therefore a filled button means the repost is on the profile that this
session knows about. Playlists have no such list, so a playlist's repost state is only what this session
wrote.

### What actually makes a write land

In order, measured end to end on a signed-in account (ThinkPhone `ZY22JQ7XL7`, 2026-12-08):

1. the write is refused — `403` + `https://geo.captcha-delivery.com/captcha/?…`;
2. while the client's `datadome` carries a **block** verdict, that address renders DataDome's "you have
   been blocked" page in both modes and there is nothing to answer. `WebBridge.resetEdgeIdentity()` drops
   the `datadome` cookie on all three origins plus the `ddSession` blob in local storage, which makes the
   next ask a first sighting;
3. the same address then renders the **slider** ("Verification Required … Slide right"), inside a host page
   on `https://soundcloud.com`. It has to be framed: answered top level, the slider shows its green tick
   and nothing is handed back — measured, the jar still held the challenge token and the retry was refused;
4. the frame `postMessage`s the cookie it earned, the host page writes it into the document, so it lands in
   the jar for `.soundcloud.com`; `ChallengeGate.onPassed` also writes it to `api-v2` and `graph`, and into
   the stored session;
5. the bridge page is reloaded against the new token and the refused write is repeated once:

```
14:03:57.789  PUT /users/…/track_likes/2213922554 -> 403 in 2143ms
14:04:10.453  PUT /users/…/track_likes/2213922554 -> 200 in  257ms  "OK"
```

After that the token is good and the rest of the writes go straight through:

| action | probe op | result | server state afterwards |
|---|---|---|---|
| like | `like` | `true` | `me/track_likes/ids` contains the track |
| unlike | `unlike` | `true` | it does not (count back to 10) |
| repost | `repost` | `true` | `me/track_reposts/ids` contains it |
| unrepost | `unrepost` | `true` | it does not |
| playlist: add a track | `playlist-add` | `true` | `playlists/2341258371` grew to 5 and contained it |
| playlist: remove a track | `playlist-remove` | `true` | back to 4 |
| playlist: create | `playlist-create` | id `2341809690` | readable, title as asked |
| playlist: rename | `playlist-rename` | `true` | — |
| playlist: delete | `playlist-delete` | `true` | `GET` answers `404` |
| follow / unfollow | `follow` / `unfollow` | `true` / `true` | `users/{me}/followings/ids` toggles |

**One write is still refused, and not by the edge**: creating a comment. `POST tracks/{id}/comments`
answers `400 {"errors":["Did not get or could not parse multiple missing params"]}` — the same answer for
the player's own shape (`?body=…&timestamp=…`, from `commentCreate` in the player's endpoint table), a
form body, a JSON body, a nested `comment[…]`, and the urn path, on three different tracks. So it is
api-v2 refusing the call itself, not DataDome: something the player sends is still missing. Deletes of
comments are unaffected (`DELETE comments/{id}` is served).

### Verifying a write on a device

A debuggable build runs one action through the same repositories the buttons use, so the ladder and the
check can be exercised without a finger:

```
adb shell am start -n app.norppa.debug/app.norppa.MainActivity --es probe like --el track 2213922554
adb shell am start -n app.norppa.debug/app.norppa.MainActivity --es probe playlist-add \
    --el playlist 2341258371 --el track 2213922554
```

Ops: `like`, `unlike`, `repost`, `unrepost`, `playlist-add`, `playlist-remove`, `playlist-create`,
`playlist-rename`, `playlist-delete`. The result is in logcat under `NorppaProbe` and in the
troubleshooting export; the server state is the only real answer, so check it independently with
`GET me/track_likes/ids` or `GET playlists/{id}?representation=full`.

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
