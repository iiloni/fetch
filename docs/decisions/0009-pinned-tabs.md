# 0009: Pinned tabs

Status: accepted (2026-12-27)

## Context

Some tabs are meant to stay: a mailbox, a calendar, a reference that is needed all week. They got lost among the others and went with
Close all. Two things were asked for, tabs that do not close along with the rest and tabs that are always in the same place, and
the owner settled on one: pinning does both, and there is no separate lock. The name was taken, too: the menu's Pin page puts a page on
the new tab page.

## Decisions

**A tab is pinned or it is not, and pinned ones come first in their set's order.** `TabModel.isPinned` is all there is. The order
stays one list, as with groups ([0007](0007-tab-groups.md)), so pill swipes, the neighbor shown as a tab closes and the strip follow
from it, and the strip's left and the switcher's bottom left are two ways to show the same first tabs. Every change goes through the pure transitions
in `PinnedTabs.kt` and `TabGroups.kt`, and what is read from disk is tidied to them.

**Pinned and grouped exclude each other.** A group stands side by side somewhere among the tabs and can be folded away; a pinned tab is always
at the front and in sight. Whichever the user asked for last wins, so no action has to be refused.

**What closes many tabs leaves pinned ones; what closes one does not.** Close all keeps them without asking, since that is what pinning is
for. A selection was made by hand, tab by tab, so closing it asks, with keeping them as one answer. A swipe on its card, its menu and
a gesture stay as they are, with the usual way to take it back: asking there would only add a step. Its chip in the strip, where it is
only an icon, has no such control, as a touch meant for the tab would hit it. A page may not close a window that was pinned,
and Back from its first page does not. The tab still knows its opener, as its page may be a sign-in's window that reports back.

**Private browsing still ends completely.** Private tabs can be pinned, but Close all and Close private tabs take them along: that nothing is left is
the point of those, and a pinned one left behind would keep the private session alive unnoticed.

**In the switcher they are the grid's bottom cards, and look like all others.** They were first small cards on a shelf that stayed in sight over the dock.
The owner found it ugly: it looked like a second kind of tab. All tabs are one pool, of which the pinned ones have the place by the dock, with no
gap after them. A pin in the close button's place tells them apart and unpins the tab; a swipe or a selection still closes it. One unpinned there becomes the last of the others rather than the first, or
its card would fly from under the finger to the top of the grid. The cost of one grid is that a long one, which opens with the active tab in sight, may have to be
scrolled to its bottom to see them.

**The switcher's grid fills from the bottom left** (2026-12-27). It was filled from the top left and then pushed to the bottom, with the pinned tabs last, so
a single one could be alone in the bottom row beside a gap. The owner asked for it to be anchored at the bottom left. The first pinned tab is there now, then the
other pinned ones to the right and upward, then the others from the newest to the oldest, which keeps the newest near the thumb. The gap is in the top
row. Only the grid turns the others' order around: the strip and swipes on the pill keep the tabs' own. Everything in it is measured, and scrolled, from the bottom, so that
a tab that comes or goes moves only the cards after it. It is still read out from the top row down, since that is the way TalkBack scrolls on.

**The strip shows them as icons unless told otherwise.** Five of them take the room of two titles. They scroll along with the
strip instead of sticking to its start, where many would leave a narrow strip no room for the active tab. Their width is the only thing the setting changes, so a chip morphs
between both on the strip's one spring (`StripMove`).

**Holding a chip and letting go opens a menu.** Holding already lifts it for split view, and a drag that means two things was ruled out in
[0007](0007-tab-groups.md), but a hold that goes nowhere meant nothing so far.

**One column.** Database version 7 adds `saved_tabs.is_pinned`, 0 for the tabs there are. The order was saved already. Private tabs are
never written.

## Consequences

- Reordering tabs by hand, when it comes, has to stop at the border between pinned and other tabs or pin and unpin across it. It must go through the same transitions.
- A tab opened next to a pinned one is not next to it if there are more pinned after it: `positionAfterChildrenOf` puts it after all of them.
- Anything new that closes several tabs at once has to decide about pinned ones: `closedByCloseAll` says which stay.
