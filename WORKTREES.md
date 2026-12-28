# Parallel development with Git worktrees

Fetch is a native Gradle project, so a checkout needs no running services: each worktree
builds into its own `build/` directories and shares Gradle's caches in `~/.gradle`. Several
agents can work side by side, each in its own worktree.

## Taking turns

Gradle builds of Fetch are heavy (GeckoView alone is about 250 MB to package). With `flock`
installed, `./scripts/dev.sh check`, `test`, `lint`, `build` and `e2e` run one at a time
per worktree, and those runs take turns for a host test slot. The slots are shared with
Catch, Throw, Bounce and Audio: every repo's runs wait in one queue, in `$DEV_TURN_DIR` (by
default `dev-turn-slots-<uid>` under `$XDG_RUNTIME_DIR`, else `$TMPDIR` or `/tmp`). The run
at the head of the queue holds a gate lock while it waits, so a run arriving later can never
take a freed slot ahead of it, whichever repo it belongs to; the runs queued behind the head
are admitted in the kernel's lock order, which is usually, but not strictly, first come,
first served. A run waiting for a slot lists the occupied slots, and exiting releases them.
Without `flock`, these commands run immediately.

At most two Fetch runs hold a slot at once, as one can take 9 GB of memory with its Gradle
and Kotlin daemons. A third waits for one of them before it joins the shared queue, in a
queue of Fetch's own (`fetch-queue.lock` and `fetch-slot-<n>.lock` in the same directory),
so the companion repos can still take the other slots. It says that it is waiting for a Fetch
build slot and lists the runs that hold them, which may themselves still be waiting for a
host slot.

A run also waits until there is memory for its build (`scripts/build-memory.py`): what a build of its kind
was measured to come to, and a margin, or half of the memory on a smaller machine.

| Run | Set aside | Waits for |
| --- | --- | --- |
| Light: `build <channel> debug`, or `test` with names that up to 5 test classes match | 6 GB | 9 GB |
| Heavy: all others, so `check`, `lint`, `e2e`, release builds and whole modules' tests | 9 GB | 10 GB |

A light run says so in its slot once it builds (`test (light) in …`). A further Gradle task, `--tests` or JVM
options on its command line make it heavy. Counted towards what a run waits for is
what is available, and what an idle Gradle daemon and Kotlin daemon hold if the run will be given them:
ones started with this checkout's settings that no project but Fetch and Audio uses. So that no two runs count on the
same memory or the same daemon, it leaves alone:

- 6 or 9 GB for every Fetch run that already holds a host slot or is building, less what its daemons hold
  by now,
- the same for every run of Audio, the owner's other native app, whose builds share Gradle's and Kotlin's
  daemons with Fetch's while both have the same settings, and
- 7 GB for the emulator of every `e2e` run that is up or about to start, less what it holds by now.

The wait for a build:

- **Where it waits:** before it joins the shared queue, with nothing held but Fetch's own locks, so
  the companion repos pass. When it is given its slot it looks again, one Fetch run at a time
  (`fetch-memory.lock`), and if the memory is gone it gives the slot back and waits outside once more.
- **What it says:** what it has, what it needs and which runs take the rest, at once and every five
  minutes. After an hour of waiting for memory it gives up with an error.
- **What it stops:** an idle daemon that no longer fits, as after a change of `org.gradle.jvmargs`,
  would stay until its idle limit. A waiting run ends one with a plain `SIGTERM`, and its
  Kotlin daemon with it, after watching it for 15 seconds: idle by its own log, used by Fetch
  checkouts alone, without any other process of its own, with nothing connected and no CPU time used.
  It never touches a busy daemon, an idle one that fits, or one whose checkout has a run in a slot. Nor
  one that Audio has used, or any while a run of Audio in a slot has yet to be given a daemon.
  It also ends an emulator left up by `--keep` that has been unused for 5 minutes, and an `e2e` run
  the one its own checkout kept, if that is what its build lacks.
- **Settings:** `FETCH_BUILD_MEMORY_MB` replaces the 9 or 10 GB a run waits for, and 0 turns the check off, also for emulators. Without
  `/proc/meminfo` or `python3` there is no check.

Gradle and Kotlin may give a light run the larger of two idle daemons and leave a heavy one the smaller. Each run
therefore counts on the pairing that leaves the least.

Runs of checkouts from before this check take the same locks and are counted by their slots, as heavy ones.

An idle daemon goes 20 minutes after its last build (`org.gradle.daemon.idletimeout`), and Kotlin's a few
seconds after Gradle's. The next build then starts cold, which takes about 10 to 25 seconds more.

**Worktrees with other settings**, as those from before a change of `org.gradle.jvmargs` or
`kotlin.daemon.jvmargs`, get along, but cannot share Gradle's daemons:

- Runs that wait for memory end the others' idle daemons in turn, so builds start cold more often. That
  is over once every worktree has taken in `main`.
- Each counts builds and emulators at its own numbers. Builds of worktrees with `-Xmx6g` come to 10 GB
  where newer ones count 9, which uses up part of the margin.
- Kotlin gives a build any daemon with at least the memory it asks for, so a newer worktree may be given
  the 6 GB one of an older worktree, but not the other way round.

`android` takes no slot and joins no queue, as in the companion repos: whoever runs it is waiting
to try the app. It does not wait for memory either, only for a build in progress in the same
worktree, since two would write the same outputs (`fetch-build.lock` in the worktree's Git
directory). A `check` that is still queued for its slot does not hold that lock, so it does not
hold `android` up. `android` releases the lock before installing on the device, so neither a slow
install nor an `android --watch` session left open keeps other runs waiting.

### Memory limits

The wait above goes by what runs usually come to. One that grows without end is stopped by a limit of its own
(`scripts/memory-limit.py`), before it takes the memory of everything else on the machine:

| What | Memory | Swap on top |
| --- | --- | --- |
| A Gradle daemon with all it starts: Kotlin's daemon and the test workers | 12 GB | 1 GB |
| The emulator of an `e2e` run | 8 GB | 1 GB |

- **What happens at the limit:** Linux first takes back memory that only caches files, and then ends the largest process
  under that limit and nothing outside it. The run fails and says that it reached its limit. If it lost a
  process because the machine itself ran out, it says that instead.
- **How:** each is started in a systemd scope of its own (`systemd-run --user --scope`), in the slice it was
  started from, so a limit on that slice still holds for all of them together. `systemctl --user list-units
  'fetch-limit-*'` lists them. A scope goes half a minute after its last process.
- **Daemons keep the limit they were started with**, also for the builds of other worktrees that are given them later.
  A build that starts with a higher limit first raises that of the daemons it may be given, and none is ever lowered.
  A daemon does one build at a time, so builds side by side have a daemon and a limit each, and
  the 12 GB have to be enough for every kind of build.
- **Long `e2e` runs** get another emulator before that: each test adds to what the emulator holds, about 1 GB a minute.
  Once it holds more than 6 GB, the run starts a new one between two tests, with the same APKs and setup, which takes about
  35 seconds. Only an emulator that the checkout's own runs started is ever replaced.
- **What is not limited:** a daemon started by a worktree from before these limits, by Audio, by `./gradlew` or by an IDE, and
  every build that is given it; and emulators that `e2e` did not start. Kotlin may give a build the
  daemon that another one started, which then counts for that other one's limit. Should Linux end it for that, a build
  that only borrowed it does not say so.
- **Settings:** `FETCH_MEMORY_LIMIT_MB` sets another limit for what a run starts, and 0 none, though a daemon it is given keeps its own. There is none either on
  GitHub, on macOS, or where the user has no systemd to ask; a machine with systemd then says why.

### End-to-end runs

`e2e` builds first and queues for the emulator afterwards:

1. **Build.** It takes its turn, a slot and the memory like any other build.
2. **Let others build.** It puts its two APKs aside in `~/.cache/fetch-e2e` and gives up the slot and
   the checkout. From here on it tests those APKs, whatever is changed or built in the checkout.
   Only another `e2e` in the same checkout waits until this one is over.
3. **Emulator.** It waits for its turn with the one emulator a host may run (below), then for 9 GB: the
   7 GB an emulator comes to in a long run, and a margin, or half of the memory on a smaller machine.
   It holds the turn to boot, install and test.

An emulator cannot take over a daemon's memory. One that waits therefore also has idle daemons of
Fetch stopped that fit, the largest first and with the same care as above, once every run in a slot
has the daemon it builds with. Waiting builds leave it its 7 GB for the first 30 minutes, or they
could keep it waiting by handing each other a daemon.

A run deletes its APKs and emulator however it ends, and those of killed runs are deleted by the next
run of any checkout. The run ends by saying how long it had the emulator.

On GitHub (`GITHUB_ACTIONS` is `true`), and without `flock`, nobody queues, so there the emulator boots
while the app builds. `e2e.yml` uses 4 runners for the full set, and 1 to 4 for a run by hand, depending on
its `filter` and `repeat`. Each installs the emulator while it builds, and runs its part of the tests
(`--shard 2/4`).

### Turns with the emulator

Runs that have built stand in line for the emulator (`fetch-emulator-queue.lock`), and the first in
line takes the turn (`fetch-emulator.lock`) once no other run has it and no emulator is up. It holds the turn
until its run is over. A waiting run says which checkout it waits for.

An emulator left up with `--keep` holds no lock or slot between runs, but others cannot start theirs
while it is up. Its checkout goes on using it ahead of the line, for as long as nobody else waits.
Once a run waits, that run ends it:

- when it has been unused for 5 minutes, which leaves time to change a test and run it again, or
- after its current run, once the waiting run has waited 15 minutes in all, so that a checkout that
  uses it again and again does not keep the others out.

The checkout's next run then stands in line and starts a new one, which takes about a minute. Still
stop it with `./scripts/dev.sh e2e --stop` as soon as you are done, and before removing the worktree.

- **No circle:** no run holds the turn while it waits for an emulator to go away, and a run that
  cannot use the emulator it kept stops it before it stands in line.
- **What is never ended:** an emulator that a run is using, or one that `e2e` did not start. Runs wait
  for one started by hand, or by another project, for as long as it is up.
- **No build waits for it:** a run in line or with the turn holds nothing that a build needs but memory,
  and a run that waits for its build is not in line, so the emulator goes to others meanwhile. Time it
  spends on its build counts as unused for an emulator that its checkout kept.
- **Killed runs:** the kernel drops their locks, and the next in line moves up. An emulator goes with
  its run, but one started with `--keep` stays up and counts as a kept one.
- **Worktrees with older scripts:** their `e2e` runs take the turn before they build, so others still
  wait for that build. They and these scripts see each other's builds, and an emulator that is about to
  start (`slot-emulator.lock`), and set memory aside for them.
- **Worktrees from before the line:** their runs take the turn first and then wait for an emulator to
  stop, still holding it. A run with these scripts gives up the emulator it kept rather than wait for
  such a run, but two older worktrees can still wait for each other until one is stopped by hand.

Hosts with at least 12 logical CPUs and 24 GiB of RAM get one slot per four CPUs, up to
four. Smaller hosts and failed detection use one. Set `DEV_TEST_SLOTS` to a positive integer
to change the limit for every repo, or `FETCH_TEST_SLOTS` for Fetch's runs alone;
`FETCH_TEST_SLOTS` wins over `DEV_TEST_SLOTS`, which wins over detection. Either one also
replaces Fetch's limit of two. Each run counts the slots it may use from the first up, so keep
the value the same in every shell that shares the queue: a run with a lower one than the
others can wait at the head of the queue, holding them up, while later slots are free.

Running `./gradlew` or `./scripts/dev.sh gradle` bypasses the queue and the wait for memory, so do not
run tests or builds with them; `./scripts/dev.sh test <class>` runs a few tests in turn. Gradle's own daemon and caches are shared
between worktrees, which is safe; its per-project locks keep one build per checkout.

## Create a worktree

Agents must work in the checkout or worktree they are started in. They must not create or
switch to another worktree unless the user explicitly asks them to.

From any checkout:

```bash
./scripts/worktree.sh create feat/floating-pill
./scripts/worktree.sh create feat/floating-pill ../somewhere-else
```

The default location is a sibling of the primary checkout: `fetch-feat-floating-pill` next
to a primary checkout named `fetch-main` (or `fetch`). The branch is created from `HEAD`
when it does not exist. Uncommitted changes in the source checkout are not carried over.
`./scripts/worktree.sh list` shows every worktree.

## Remove a worktree

From another checkout:

```bash
./scripts/worktree.sh remove feat/floating-pill [-y] [--delete-branch] [--strict]
```

Or from inside the worktree itself, as an agent's final command:

```bash
./scripts/worktree.sh self-remove -y [--delete-branch]
```

Removal refuses the primary checkout, the checkout running the command, and worktrees with
uncommitted changes, untracked files or unexpected ignored files. Build output and caches
(`build/`, `.gradle/`, `.kotlin/`, `.cxx/`) are disposable; local configuration and signing
material (`local.properties`, `.idea/`, keystores) are not, and block removal until moved.
Pass `--strict` to refuse build output too. Without `-y` it asks before removing. The branch
is kept unless `--delete-branch` is given, which uses a non-forced `git branch -d`, so
unmerged work is never deleted. `self-remove` runs the primary checkout's copy of the
script, so the primary checkout's `main` must include it.

To remove every other worktree, run this from the primary checkout while it is on `main`:

```bash
./scripts/worktree.sh remove-all [-y] [--delete-branch]
```

## Parallel schema changes

Worktrees isolate builds, not Git history. Room versions are sequential and each needs a
migration and an exported schema in `core/data/schemas`, so two branches that each bump the
database version will conflict. Let one agent own schema changes at a time. If two branches
both bump it, merge the first, then rebase the second onto it, renumber its version and
migration, and regenerate its schema.
