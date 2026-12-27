# 0007: Tab groups

Status: accepted (2026-12-22)

## Context

Regular and private tabs were flat lists. Many tabs need gathering under a name, in the tab switcher
and the Expanded tier's strip alike, surviving a restart for regular tabs and leaving no trace for
private ones. The switcher's hero transition needs the tab on screen to have a card, and the strip
already gives holding, dragging and swiping a chip a meaning.

## Decisions

**A tab names its group; the order stays the tabs'.** `TabModel.groupId` says which group a tab is in,
and a `TabGroup` holds only a name, a color and whether it is collapsed. A group's tabs always stand
side by side in their set's order, and a group exists only while it has a tab. So a group's place needs
no storing, pill swipes and "next tab" work as before, and there are no empty groups to manage. Every change
goes through the pure transitions in `TabGroups.kt`, which keep both rules; what is read from disk is
tidied to them.

**Collapsed groups keep the tabs on screen in sight.** The active tab and split view's other pane still
show in a collapsed group, so the strip never hides the page being looked at and the switcher's zoom
always has a card to land on. Pill swipes still go through the folded tabs: the order is one list, whatever is
folded, and a swipe back always undoes a swipe.

**Where tabs go.** A new group stands where the first of its tabs stood; added tabs go to the end of the group;
removed ones right after it; ungrouping moves nothing. A link opened from a grouped tab joins its
group, while New tab opens outside any, and passes over a new tab page that is in one unless it is on screen. Closing the active tab shows a neighbor from its own group
first, and one folded away last.

**Regular groups are rows, private ones are not.** Database version 5 adds `tab_groups` (a random id, name,
color, collapsed, and when it last changed) and `saved_tabs.group_id`, behind `SavedTabRepository`,
which writes the tabs and their groups in one transaction. Ids are never reused and colors are stored by name,
so that sync could be added without changing callers. There is no foreign key: a tab whose group is
missing is restored outside any. Private groups live in the controller's memory only, are never handed to the
repository, and end with private browsing.

**Tabs are grouped by selecting them in the switcher**, not by dragging chips: holding a chip already
lifts it for split view, and a drag that means two things is worse than one more tap. In the strip a label folds
its group with a tap and opens its name and color when held.

**Closing many regular tabs is undone, closing many private ones is confirmed.** Tabs closed in the switcher stay
open but hidden until the undo bar goes, so undoing brings back order, active tab, groups, history and
form contents exactly, for one tab or all of them. A private tab never waits hidden, so closing more
than one of them at once asks first.

**A group is one tinted card, and the switcher lays its grid out itself.** Lines around a group's header and each
of its cards told groups apart, but with several of them the grid was mostly lines. One wash of the group's color with
the cards on it needs none. The card takes the whole width in every window, with its tabs in as many columns as the grid has:
narrower groups with others piling up beside them, as in masonry, were tried on tablets and dropped. Compose's lazy
grids have no item that holds others while each of those still scrolls, moves and fades by itself, and cannot tell where
a card out of view lies, which dragging a selection needs. So `switcherPlan`, a pure function, says where everything goes,
and `TabGrid` composes what is near the screen and moves things from plan to plan.

**A drag selects in the order the grid fills up** ([0009](0009-pinned-tabs.md)), from the tab held to the one under the finger, whatever the columns made of
the order: what lies between the two on the grid is chosen, along with the tabs folded away in between.
A group's own cards fill it from the bottom left as well, or a finger coming up into it would choose all of it at once.

**Six colors, none of them an accent**: blue, teal, green, amber, rose and slate, each with a light and a
dark shade ([0002](0002-design-system-and-glass.md)). The accents keep meaning "active" and "private".
A name is optional, as a color alone can be enough; assistive technology then reads the number of tabs.

## Consequences

- Chips in the strip no longer all have the same step between them: `StripLayout` holds where each entry stands.
- The strip animates its entries' widths itself (`StripMove`) rather than through the list's item animations. Those move an
  entry but resize it at once and fade those that leave on top of the rest, so folding a group flashed the active tab's title
  and close control. One progress now places the chips, the active backing and each group's tint, which is why
  the tint can be one shape: drawn piece by piece with the entries, it showed a seam between them.
- Reordering tabs, when it comes, must go through the same transitions to keep groups whole.
- Groups are not workspaces: they do not hide other tabs, and closing a group's tabs forgets it.
