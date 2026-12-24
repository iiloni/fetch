# Parallel development with Git worktrees

Fetch is a native Gradle project, so a checkout needs no running services: each worktree
builds into its own `build/` directories and shares Gradle's caches in `~/.gradle`. Several
agents can work side by side, each in its own worktree.

## Taking turns

Gradle builds of Fetch are heavy (GeckoView alone is about 250 MB to package). With `flock`
installed, `./scripts/dev.sh check`, `test`, `lint`, `build` and `e2e` run one at a time
per worktree, and those runs take turns for a host test slot. The slots are shared with
Catch, Throw and Bounce: every repo's runs wait in one queue, in `$DEV_TURN_DIR` (by
default `dev-turn-slots-<uid>` under `$XDG_RUNTIME_DIR`, else `$TMPDIR` or `/tmp`). The run
at the head of the queue holds a gate lock while it waits, so a run arriving later can never
take a freed slot ahead of it, whichever repo it belongs to; the runs queued behind the head
are admitted in the kernel's lock order, which is usually, but not strictly, first come,
first served. A run waiting for a slot lists the occupied slots, and exiting releases them.
Without `flock`, these commands run immediately.

At most two Fetch runs hold a slot at once, as one can take 10 GB of memory with its Gradle
and Kotlin daemons. A third waits for one of them before it joins the shared queue, in a
queue of Fetch's own (`fetch-queue.lock` and `fetch-slot-<n>.lock` in the same directory),
so the companion repos can still take the other slots. It says that it is waiting for a Fetch
build slot and lists the runs that hold them, which may themselves still be waiting for a
host slot.

`android` takes no slot and joins no queue, as in the companion repos: whoever runs it is waiting
to try the app. It waits only for a build in progress in the same worktree, since two would write
the same outputs (`fetch-build.lock` in the worktree's Git directory). A `check` that is still
queued for its slot does not hold that lock, so it does not hold `android` up. `android` releases
the lock before installing on the device, so neither a slow install nor an `android --watch`
session left open keeps other runs waiting.

`e2e` holds its slot from the build until its emulator is gone, as the emulator takes 4 to 6 GB
beside Gradle's daemons. Only one emulator may run on a host, so before it joins any queue for a
slot it waits for other Fetch runs with one (`fetch-emulator.lock` in the same directory) and then
for any other emulator, whoever started it. It starts nothing with less than 8 GB of memory
available. An emulator left up with `--keep` holds no slot between runs, but every other `e2e` run
waits for it: stop it with `./scripts/dev.sh e2e --stop` as soon as you are done, and before
removing the worktree. An `android` in the same worktree waits until the `e2e` run is over, as
that holds the build lock throughout. Emulator files are in `~/.cache/fetch-e2e` while a run lasts.

Hosts with at least 12 logical CPUs and 24 GiB of RAM get one slot per four CPUs, up to
four. Smaller hosts and failed detection use one. Set `DEV_TEST_SLOTS` to a positive integer
to change the limit for every repo, or `FETCH_TEST_SLOTS` for Fetch's runs alone;
`FETCH_TEST_SLOTS` wins over `DEV_TEST_SLOTS`, which wins over detection. Either one also
replaces Fetch's limit of two. Each run counts the slots it may use from the first up, so keep
the value the same in every shell that shares the queue: a run with a lower one than the
others can wait at the head of the queue, holding them up, while later slots are free.

Running `./gradlew` directly bypasses the queue. Gradle's own daemon and caches are shared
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
