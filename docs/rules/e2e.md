---
paths:
  - "app/src/androidTest/**"
  - "scripts/e2e.py"
  - "scripts/e2e-main.py"
  - ".github/workflows/e2e.yml"
---

# End-to-end tests

`app/src/androidTest` (`org.iloni.fetch.e2e`) has the only tests with the real engine, its surface and Android under them.
`./scripts/dev.sh e2e <filter>` (`scripts/e2e.py`) runs each in a new process of a cleared Fetch Dev, on an offline, headless emulator that the run
creates, starts and removes, whatever way it ends. It needs KVM and the `android-36` `google_apis` `x86_64` system image.

**The usual setup is a quick one** (FET-202), twice as fast as a phone's display and a plain debug build on the same machine:

- **Half size:** 540 × 1200 pixels at 210 dpi, so as many dp as a phone of 1080 × 2400 at 420. Tests give sizes in that phone's pixels:
  `resizeDisplay` converts its own, and `fetch.px(…)` any other that is compared with the screen's.
- **Compiled:** Android compiles Fetch once it is installed, which it only does for an app that is not debuggable. So the manifest of this build lacks
  that mark (`-Pfetch.notDebuggable`), and `run-as` and a debugger do not work. All else is the debug build, `BuildConfig.DEBUG` included.

**`--full-size` has neither**: all of the pixels, and the debug build as it is. The full set runs like that once a week, for what only shows there: a line
one pixel wide, or a bug that needs slow drawing. Take it to look into a failure of that run, to write a test about either, and for `run-as` or a
debugger: `./scripts/dev.sh e2e --full-size <filter>` here, or `-f full_size=true` beside the `filter` on GitHub.

- **Where.** Targeted runs go to GitHub, of the branch as pushed:
  `gh workflow run e2e.yml --ref <branch> -f filter=LinkPreviewTest,SignInWindowTest`. Name everything in one run, as a second one on
  the same branch cancels the first. The emulator here is for writing or debugging a test, and for recordings
  the owner asks for.
- **Which to run.** Run the tests for what changed before a PR that touches the engine adapter, a page's surface or cover,
  tabs and sessions, downloads, folding or `MainActivity`, or that moves GeckoView. `check` compiles these tests but does not run
  them. Do not run the full set locally as a routine finishing check: it runs on GitHub (`run e2e`, see `docs/ci.md`).
- **On `main`** the full set runs twice a day and before a release, once a week at full size, and repeats what failed 10 times (`docs/ci.md`, "The full run on `main`").
  `python3 scripts/e2e-main.py latest` prints the last result.
- **Options.** `filter` picks tests by part of their `Class#name`, or by any of several such names separated by commas. A name that matches no
  test fails the run before it builds. `--repeat <n>` runs them n times. `--shard 2/4` runs the second of four parts
  of all that, as GitHub's runners do for the full set (fewer share a small run, see `docs/ci.md`); without it everything runs.
  `--repeat-failed <n>` runs each test that failed n times more on a new emulator, and passes if it then passes every time.
- **It builds first and then queues for the emulator**, and tests what it built: you can go on changing and building the
  checkout meanwhile.
- **A failure** leaves its screenshot, accessibility tree, browser state and logcat in `app/build/reports/e2e`. Those of a repeat are in a folder
  that ends in `.again.<n>`.
  `scroll.txt` there, of a test with a `ScrollLog`, has where its pages were and who moved them, also after a tap.
- **A lost emulator** does not end the run. Android can restart by itself, which was seen once in 130 emulators (FET-215) and whose cause is not known. The
  run then starts a new emulator and goes on, beginning with the test that was interrupted. It says `LOST the emulator during …` there and `Lost 1 emulator in this run`
  at the end, also if every test passes, with the kernel's last lines. Look at those first: they should name the cause.
  - **All that is left of it** is in `app/build/reports/e2e/lost-emulator.<n>`, on GitHub in the artifact `e2e-reports-<n>`, also of a run that passed: the kernel's last
    messages (`console-ramoops-0.txt`, and after a panic `dmesg-ramoops-0.txt`), Android's log from before (`logcat-before.txt`) and what the test had said (`instrumentation.txt`).
  - **A second loss during the same test fails that test.** Then something in it probably brings the phone down, so look into it as a bug.
  - **The fourth loss ends the run** with an error, and so does the second of an emulator that froze, as each takes 10 minutes to be noticed. An emulator ended for its memory (below) ends it at once, and so does a loss in uBlock Origin's upgrade, whose steps need
    the emulator that they began on.
- **Where the time goes:** `steps.jsonl` there, and in the artifacts `e2e-steps-<n>` on GitHub, has a line for each test, also for those that passed. Each
  step of `FetchDriver` is `[when it began, how long it took, what it was]`, in ms. A step within another is listed before it, and a test that crashed
  or hung has those until then. This prints the 20 longest:
  `jq -r '.test as $t | .steps[] | [.[1], $t, .[2]] | @tsv' app/build/reports/e2e/steps.jsonl | sort -rn | head -20`

## uBlock Origin's upgrade

`UBlockUpgradeTest` is the one test with the network on: it installs uBlock Origin from addons.mozilla.org. No other run includes
it, and an offline one that names it fails at once. Run it for every update of the pin (`chore/ublock-bump`), and for a change to the installer:

`gh workflow run e2e.yml --ref <branch> -f ublock_upgrade=true`

- **It takes about 6 minutes**, and `-f repeat=3` about 10. It upgrades from the release `main` had before to the branch's, both read from
  the history of `UBlockOrigin.kt`, so there is nothing to edit. More rounds than twelve may not fit in the job's 45 minutes. It and
  a run with a `filter` on the same branch cancel each other, so start one after the other.
- **Its steps**, each a new start of Fetch that looks at a page in a regular and a private tab: a file with another hash is refused and ads
  show; the previous release blocks; it still does while the upgrade waits; the upgrade blocks after a restart, and after another; a
  fresh install blocks, and its popup turns it off and on for a site. The log of "Run the tests" has the releases, what each step saw, and `6 of 6 passed.`
- **The upgrade takes two starts.** GeckoView keeps it for the next one (`-101`), as uBlock Origin asks. Only if it comes before uBlock
  Origin is up does it "take effect at once", as the log then says. Both are fine.
- **A failure that names the network or addons.mozilla.org** says nothing about the release: run it again. `ad=shown` or `box=shown` after an
  install means that uBlock Origin does not block. The artifact `e2e-reports-1` has every step's logcat (tag `FetchAdBlocker`).
- The test sets the installer's pin by reflection, so that no build of Fetch has a way to choose a release. It fails if
  `UBlockOriginInstaller.pin` or `GeckoBrowserEngine.installer` gets another name.

## Writing them

- Add one when something only the real engine or Android can show was wrong or is at stake. A unit test with the fake
  engine comes first wherever it can fail for the same reason.
- `FetchDriver` acts as a user does (its own touches, controls that UI Automator finds by what assistive technology is told) and reads the
  display's own pixels. `FixtureSite` is the website they browse, a server inside the test process.
- Wait with `await`, never a fixed sleep. Check what is on the glass or what the site received, and show that the test
  fails without the change.
- Send touches and keys through `FetchDriver`, also in Android's own screens, and not with UI Automator or the instrumentation. Those wait for
  Android's own window animations, and Android can lose sight of the end of the splash screen's when Fetch is slow to take over from it. Every
  tap then takes 10 s, and the test still passes. A slow test whose logcat has `Timed out waiting for animations to complete` with
  `starting_reveal` had just that, and says nothing about Fetch.
- The emulator has a hardware keyboard, so Android shows none on the screen. A test that needs a real one sets `show_ime_with_hard_keyboard`
  to 1 and back, as `KeyboardTest` does. It comes up a second or two after the tap.
- Gboard may show itself whatever that setting says. A test that needs no keyboard at all switches to `:linkapps`' `PlainKeyboard`, as
  `LostKeyboardTest` does.
- uBlock Origin's download never ends in these tests (`FetchDriver.holdAdBlocker`): failing, as it would offline, it would put a banner over
  the page some seconds into a test. A test about that banner needs `FetchDriver(installsAdBlocker = true)`.
- `--keep` leaves the emulator up for the next run (4 to 7 GB of memory); end with `./scripts/dev.sh e2e --stop`. Other worktrees' runs wait for it, and end
  it once it has been unused for 5 minutes, or after a run once they have waited 15 (`WORKTREES.md`).

- `:linkapps` builds the other apps that tests need, which `scripts/e2e.py` installs beside Fetch. Android hides those from Fetch as it
  does real ones, but never a package that instruments it, so do not put a stand-in for another app in `src/androidTest`.

## Devices

- Never run Gradle's `connected*` or `install*` tasks: they act on every attached device, and connected tests uninstall Fetch Dev
  afterwards, with its tabs and settings. `dev.sh e2e` only assembles with Gradle and names its emulator in every adb command.
- Several headless emulators alongside Gradle daemons can run the 30 GiB host out of memory: check `adb devices` first and keep at
  most one worker emulator running at a time.
- The emulator grows by about 1 GB a minute for as long as it runs tests, and never gives that back. One that reaches 8 GB, and 1 GB of
  swap, is ended, and its run fails and says so (`scripts/memory-limit.py`). To stay below that, `e2e.py` replaces it between two tests once it
  holds more than 6 GB, about every 12 tests, and says so (`ROOM_FOR_A_TEST_MB`). Without a limit, as on GitHub, it is only replaced above
  5 GB between rounds of `--repeat`.
- Keep AVDs, recordings and other large files out of `/tmp`, which some hosts hold in RAM: use a directory under `~/.cache` and
  delete them when finished.
