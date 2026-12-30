# Voice Bubble

Free Android voice typing: a floating mic bubble that shows while a keyboard is open, turns speech
into text on the phone, and types it into any app.

Full history, decisions and to-dos: `memory/MEMORY-BOOK.md` in the private repo
`alonhasfri/shared-project` (section 2).

## Key facts

- Speech to text runs on the phone: Whisper (whisper.cpp v1.7.6, two native builds, "base" and
  "fast" with i8mm, picked at runtime, flash attention on) and the sherpa-onnx streaming "Live"
  engine. With those, the voice never leaves the phone.
- Two faster, more accurate engines that use the internet (opt-in, in Speech model): "google" = Android's
  SpeechRecognizer (Google's speech service, like Gboard; `GoogleSpeech.kt`, restarts itself after pauses, formatting on
  Android 13+) and "cloud" = Whisper large-v3 turbo on Groq with the user's free `gsk_` key (`Cloud.kt`, falls back to the
  phone model). Both feed the same `afterSpeech()` steps in BubbleService.
- Offline backup "parakeet" (`Parakeet.kt`, NVIDIA Parakeet TDT 0.6B v3 int8 via sherpa-onnx OfflineRecognizer,
  672 MB from csukuangfj on Hugging Face): used automatically when there's no internet, or on a phone call with the
  Google engine (Android's recognizer can't use the mic during calls; our own recorder can, and the owner relies on
  dictating during calls). Can also be picked as the main engine.
- "deepgram" engine (`Deepgram.kt`): Nova-3 streamed over a WebSocket (OkHttp) as you talk, user's own key; falls back
  to one Deepgram upload, then Parakeet, then Whisper.
- "mega" engine (`Mega.kt`): picks per dictation Deepgram → Groq → Google → Parakeet → Whisper, skipping ones that
  can't work now (no key/internet, call for Google, unsupported language, recent credit/limit failure: `Mega.rest`).
  "Double-check (Mega Best)": Groq hears the same recording next to Deepgram; `Mega.choose` keeps the better text
  (AI merge from their words only, else heuristic).
- Smart Mega (in `Mega.kt`): `room()` measures background vs speech loudness per recording (noisy → remembered 3 min,
  Deepgram gets Groq's double-check automatically: "Double-check in noise"); `louder()` boosts quiet speech before
  Groq/Parakeet/Whisper; `weakNet()` (Android's bandwidth estimate + a Deepgram HEAD probe) prefers Google/Parakeet;
  "Learn which engine works best": uses / failures / corrections (undo, scratch, correction within 30 s) per engine and
  room, an engine that often went wrong moves down in `pick()`. Mic-blocked warning after 3 s of silence. Short dictations (`expectShort`: one-line box, or your last
  dictations in that app were ~3 words or fewer, "megaLen_<app>") → Google first, the fastest.
- Translating while you talk: `PreTranslate.kt` translates finished sentences (or ~12-word pieces) in parallel while
  you keep talking, shown next to the bubble only; on stop just the last piece is left (`Ai.translateChunk`).
- Commands: the command word is matched by sound, also when heard in another alphabet (`Commands.skeleton`, Hebrew /
  Cyrillic → Latin consonants), and boosted in Google (EXTRA_BIASING_STRINGS) and Deepgram (keyterm, English).
  "<word>, correction, author (like the author of a book)" fixes a misheard word in the last text (`Cmd.Correct`,
  "X not Y" without AI, `Ai.correctMisheard` with AI).
- Language default is "keyboard" ("Same as my keyboard", `KeyboardLang.kt`: the current keyboard subtype's language;
  on Windows the input language of the target window). Resolved at the start of each dictation for every engine.
- Modes (`Modes.kt`, `ModesActivity`, `ModeEditActivity`): saved settings that sit ON TOP of the normal ones while on
  (overlay "modeOverlay" read by Prefs getters, Styles.get/forApp, Features.isOn; setters call `Modes.release`). Voice:
  "<word>, school mode" / "…mode off" (`Cmd.Mode`, names via `Commands.modeNames`). Auto-on per app or time window,
  checked at the start of each dictation. Share codes `VBM1:`.
- Packs / Explore (`Community.kt`, `ExploreActivity`): bundles of custom characters, dictionary words, shortcuts,
  modes and skins; share codes `VBP1:`, voicebubble://pack?c=… links and text shared to the app. Data only: guides
  lose links, lengths capped, skins rebuilt via SkinArt.parseSpec, shortcut links flagged in the preview. Install adds
  only what you don't have and records it ("installedPacks"), remove takes exactly that away. Featured list:
  `packs/index.json` + `packs/*.json` in this repo (served raw from GitHub; a unit test loads each one).
- Command library (`CommandLibrary.kt`, `CommandsActivity`): searchable list built from the real syntax, practice box,
  most-used (counted in "cmdUse"), your shortcuts/modes; "<word>, what can I say" (`Cmd.Help`) shows a short list next to
  the bubble; reachable from Home, the Writing tab and the quick menu.
- Reactions: "roast that", "make a funny response", "respond professionally" are `Cmd.Reply` tones.
 (The owner did NOT want a "character battle" feature: don't add one.) Instant callouts: a dictation
  that is exactly one shortcut is typed at once, no AI steps (`Words.exactShortcut`). Corrections feed `offerWord`, which learns quietly (no
  "add to dictionary?" pop-up, the owner removed it): said corrections at once, hand fixes the 2nd time; learned fixes + dictionary go to Google bias / Deepgram keyterms. Live box:
  words the engine hasn't settled are grey italic. Mega also weighs mixing Hebrew+English (→ Groq, language auto) and
  fast talking.
- Custom commands (`CustomCommands.kt`, `CustomCommandActivity`, Explore → Create a command): phrase + actions (type,
  ai, reply, translate, persona, mode, feature, open app); matched first in `parseRest` (`Commands.customPhrases`), or
  "bare" (the whole dictation is the phrase). Travel in packs ("open" actions are dropped when shared).
- Community marketplace (`Market.kt`): Firebase project `voice-bubble-community` (Spark, no Analytics), anonymous
  auth + Firestore REST (no Firebase SDK). Collection `packs` {owner, name, nameLower, icon, about, author, kind
  pack|command, tags, code (VBP1), created, downloads, ratingSum, ratingCount, reports, hidden} + `ratings/{uid}`,
  `reports/{uid}`; `profiles/{uid}`. Security rules live in the Firebase console (copy in this chat history); they allow
  owner edit/delete, +1 downloads, one rating / one report per person, hidden after 3 reports. Search is done on the phone
  over up to 300 items (no composite indexes needed).
- Tutorial (`TutorialActivity`): 7 short steps you actually do (turn on, dictate into a practice box, "scratch that",
  swipe down, swipe up, a character), Back / Skip / Continue, progress in "tutStep"/"tutDone", a coach-mark next to the
  real bubble (`BubbleService.showTip`), detection via cmdUse counts and quickMenuAt/quickPhrasesAt. Card on Home until
  done; Settings → "Take the tour again".
- Look (3.0 redesign; the owner found the old UI bad): one accent (#7564F5), titles in Fredoka (`Ui.display`,
  `res/font/fredoka.ttf`, OFL, has Hebrew), rows with a plain accent line icon (no coloured icon boxes; the "tone"
  arguments only matter for red/gold), cards without borders, own switch (`Ui.Toggle`) and radio (`Ui.radio`), dialogs
  themed in `styles.xml`. Dark bg #10121C, cards #1B1F32; light bg #F6F5F1.
- Home: hero = your own bubble skin, big, with sound bars (`WaveView`), tap or button to turn on/off; "Quick actions" =
  4–6 tiles you choose ("quickTiles"), "All features", activity card. Sections open with MainActivity extra "section" =
  writing | options | activity | all.
- Everything that opens next to the bubble uses `Popup.kt` (panel, pills, `Flow` layout) and `BubbleService.showPanel`
  (above the keyboard, light/dark like the app; quick menu and phrases close on a tap outside, replies don't).
  Swipe down = `QuickMenu` (tabs Voice / Speech / Writing / Bubble; round switches, sliding pills with "Show all", skins
  as pictures). Swipe up = quick phrases as pills, pencil = edit (SettingsActivity extra "edit" = phrases).
- Quiet voice (`Quiet.kt`, `Feature.QUIET`, pref "quietVoice", also on Windows): for whispering. Boosts the sound live in
  the recorder (up to 14×, high-pass 120 Hz, never raises the pauses), `hasSoftSpeech` instead of the fixed loudness limit,
  no start/stop sounds, Mega puts Google last (it opens the mic itself, can't be boosted) and double-checks.
  "Notice whispering" (pref "quietAuto", on by default): `Quiet.Boost` hears that speech has no vocal-cord buzz
  (`Quiet.buzzes`, pitch autocorrelation) → after ~1.3 s of whispering the boost starts and lifts what came before;
  normal talking switches it off. The next dictations expect a whisper for 10 min (`Quiet.softLately`). A miss by Google
  in Mega also makes the next try use another engine.
- Animations (`Motion.kt`, in `BubbleView`, `BubbleService.burst/leave`, Home, pop-ups): bubble pops in with rings, colour
  spreads on state changes, green tick when typed, shrinks away when off; Home slides in once; menus grow out of the bubble.
  All via Android animators, so "Remove animations" on the phone turns them off.
- Typing into apps (`InsertService.insert`): on Android 13+ like a keyboard (`flagInputMethodEditor`, `commitText`), else as a
  fallback "set text" + a cursor nudge (`showCursor`): YouTube comments looked blank after "set text". No Undo button
  after typing (the owner removed it, the keyboard has one); "scratch that" still works.
- An empty WhatsApp box reports its grey hint ("הודעה" / "Message") as text: always read a box through `InsertService.textIn` /
  `BoxHint`, never `node.text` alone.
- Bubble height above the keyboard goes through `SteadyTop`: key balloons made the keyboard look taller and the bubble jump.
- To see screens without a phone: Robolectric (native graphics) in a temporary test that draws activities to PNG (`ShadowChoreographer.setPaused(true)`
  + idle 40 ms per frame for animations); not kept in the repo.
- Conversation Memory (`Memory.kt`, `MemoryActivity`; off by default): short-term per app + chat title
  (`InsertService.chatTitle`), RAM only, 30 min idle, cleared on screen off / bubble off; your dictations + the screen
  snapshot taken when you use reply/summary. Long-term facts ("<word>, remember that …", editable). Added to reply /
  summary prompts and to plain rewrites that refer to "earlier/that person". Commands `Cmd.Remember/Forget/Recall`
  ("what did I say about …"). Banking/password apps never remembered, password fields never read.
- Settings (`SettingsActivity`): a search over every setting in the app (index with synonyms → opens the right screen),
  then 10 categories (extra "cat"): speech, bubble, writing, ai, commands, memory, permissions, appearance, devices, about.
- Quick Settings tile starts the bubble directly (no app screen); only if Android refuses does it fall back to the
  see-through StartBubbleActivity.
- AI features (characters, rewrite, translate, reply, summarise, fixing mistakes) use the user's
  own key: OpenRouter `sk-or-` (usual, free), Claude `sk-ant`, or Gemini.
- Two APKs:
  - `voice-bubble.apk` (basic): copies the text to paste, no accessibility service.
  - `voice-bubble-autotype.apk`: accessibility service "Voice Bubble: type into apps". This is the
    one the owner uses.
- Windows version in `desktop/` (its own Gradle build, Kotlin/JVM + Swing, no Android SDK): it compiles the
  phone's shared code files from `app/src/main/java` (list in `desktop/build.gradle.kts`) on top of a tiny
  `android.content.Context`/`SharedPreferences` stand-in. Keep those shared files free of other Android APIs (Android-only
  drawing for skins lives in `SkinDraw.kt`). whisper.cpp is built as `voicebubble_base.dll` from `desktop/native`.
  Bubble = always-on-top window, Ctrl+Shift+Space hotkey (JNativeHook), types by clipboard + Ctrl+V (JNA tracks the
  target window). The window copies the phone's design (Ui.kt) with its own painted kit (`Kit.kt`, `Theme.kt`, the phone's
  `ui_*.xml` icons via `Icons.kt`), never system-looking Swing. `VoiceBubble --transcribe file.wav` prints the result (handy for testing on Linux with xvfb); `--open home2|skins|settings…` opens a screen for screenshots.
  Phone → computer: `Transfer.kt` (shared). Phone Settings → Move to your computer shows a 16-letter code (Wi-Fi IP +
  secret); the PC (gear → Move from your phone) fetches straight from the phone on port 47614, AES-GCM with the secret.
  Long code `VB1:` (gzip+base64) when they can't reach each other. Per-device settings (model, positions…) aren't moved.
  Downloads: `releases/latest/download/VoiceBubble-Setup.exe` (installer) and `VoiceBubble-Windows.zip`.
- Processing order: voice commands → emoji by name → filler remover → numbers & dates → style per
  app → dictionary/word packs → shortcuts → AI fixes mistakes → character → translation →
  Roblox-safe words → length limit.
- CI `.github/workflows/build.yml` runs on every push to `main`: NDK 26.3.11579264, CMake 3.22.1,
  sherpa-onnx 1.13.5 AAR, unit tests, both APKs; a `windows` job (windows-2022, jpackage); then `publish` makes ONE
  release `voice-bubble-<N>` with the APKs + Windows files, marked Latest.
  Build number (VERSION_CODE) = run number + 100, which continues the builds from combo-checker (up to 63); it only
  makes updates install. The version people see comes from the `VERSION` file ("2.0"): the release is titled
  "Voice Bubble 2.0", a rebuild of the same version gets 2.0.1, 2.0.2 automatically. Tags stay `voice-bubble-<N>`
  (old apps' update check reads them). Bump `VERSION` when shipping: +0.1 for new features, +1.0 for big changes,
  leave it for small fixes.
- It publishes only when the `SIGNING_KEYSTORE_B64` secret is set. It must stay the same key, or
  installs stop updating. Never commit it.
- The `models` release hosts `ggml-distil-small.en-q8_0.bin`.
- Moved here from combo-checker on 15 Nov 2026. The old releases there are kept, and build 63 there
  points the update check here.

## Standing rules

- Long messages are shortened into one message, never split.
- Royal mode (1500s royal) replaces Shakespeare, with no "talking to peasants".
- Characters must keep the user's meaning and words. Never type random text when the AI fails;
  fall back to the instant character or the user's own words.
- Keep the unit tests passing (CI runs them before building).
