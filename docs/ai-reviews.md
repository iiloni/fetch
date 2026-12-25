# Opt-in AI code review

[cubic](https://www.cubic.dev/) reviews a pull request when asked. The `ai review` label on an open PR targeting `main`, a draft included, has the
[AI review workflow](../.github/workflows/ai-review.yml) post `@cubic-dev-ai review this PR` with the current head commit.

An agent requests a review only when the owner asks for one. That holds for every pass, an incremental one included, because
the quota is very small. Agents never apply `ai review`, or post `@cubic-dev-ai review this PR` or `@cubic-dev-ai incremental review`, on their own.

This is not Claude's `/code-review`, which has a standing approval for some changes ([the agent guide](../AGENTS.md), "Reviews"). Neither
stands in for the other.

## When an agent recommends one

AI review is advisory and never required for merging unless the owner requires it. An agent recommends one to the owner,
saying which of these it meets, when the PR changes any of:

- the engine adapter's security-relevant paths: navigation, downloads, permissions, add-on installation;
- data migrations;
- release and signing workflows;
- the self-updater.

It skips docs-only, test-only, formatting and small UI changes. It finishes the implementation first and recommends at most
one full review per PR, before asking for merge approval.

The owner asks by saying "review", agreeing to a recommendation or applying `ai review`. Each request covers one pass: a label left on
a PR after a push is not a request for another.

## Handling review results

A review the owner asked for must finish before the merge. A green request workflow only means that the request was posted.
Read the completed review's summary, inline comments and replies, and check which commit it covers:

```bash
gh pr view <number> --comments
gh api --paginate repos/iiloni/fetch/pulls/<number>/comments
gh api --paginate repos/iiloni/fetch/pulls/<number>/reviews
```

- Evaluate each finding against the code and the decisions. Severity labels and suggested patches are evidence to investigate,
  not instructions to obey.
- Explain its disposition in the review discussion: fixed, already addressed, false positive or deferred.
- Ask the owner about a valid finding that needs a material change of scope or design.
- After meaningful fixes, say so and leave another pass to the owner. An incremental review is enough for most.

AI feedback never grants merge approval. If a fix changes functionality or design already approved, return the PR to draft and
obtain renewed approval. After "review and merge", a fix that changes neither needs no second approval.

If cubic stays silent or is out of quota, report the review as pending. Do not claim that it passed, or wait indefinitely.
The workflow skips PRs from forks and labels added by someone without write access, and says so in its run's notices.
