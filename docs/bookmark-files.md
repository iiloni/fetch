# Bookmark files

Fetch exports all bookmarks to a file and imports them from one, from the Bookmarks sheet's menu
through Android's document picker. It knows two formats and tells them apart by their contents, not by
the file's name or type.

## HTML

The Netscape bookmark file that Chrome, Firefox, Safari and most other browsers import and export. It
keeps folders, titles, addresses and dates to the second. Tags, descriptions, separators, icons and
keywords in other browsers' files are passed over. A file is taken for one by its
`NETSCAPE-Bookmark-file` document type or, without any, by a `<DL>` list that is not in a web page: a saved
page is refused, whatever lists it has.

## JSON

Fetch's own format: UTF-8, with everything Fetch stores. An import still only takes web addresses from it (see
below), so a bookmark typed in as `about:` or `mailto:` is in the file but does not come back.

```json
{
  "format": "fetch-bookmarks",
  "version": 1,
  "exportedAt": "2026-01-31T12:00:00Z",
  "children": [
    {
      "name": "Work",
      "createdAt": 1767225600000,
      "updatedAt": 1767225600000,
      "children": [
        {
          "title": "Example",
          "url": "https://example.com/",
          "createdAt": 1767225600000,
          "updatedAt": 1767225600000
        }
      ]
    }
  ]
}
```

| Key | Where | Meaning |
| --- | --- | --- |
| `format` | file, required | Always `fetch-bookmarks`. |
| `version` | file, required | The version of this format, now `1`. |
| `exportedAt` | file | When it was exported, in ISO 8601. For people: an import does not read it. |
| `children` | file and folders | What is inside, folders and bookmarks. An entry that has it is a folder, even an empty one. |
| `name` | folders | The folder's name, exactly as stored. Folders side by side may share one. |
| `title` | bookmarks | The bookmark's name. Without one, the address stands in. |
| `url` | bookmarks | The full address. |
| `createdAt`, `updatedAt` | folders and bookmarks | Milliseconds since 1970 in UTC. Missing or future dates become the time of the import. |

The order of `children` is the order they are in, folders and bookmarks each among themselves: Fetch writes a folder's folders
before its bookmarks. HTML files keep the order in the same way. Files from before Fetch had an order of its own are by name, and read the same.

Keys may come in any order. Readers pass over keys they do not know, so adding one does not need a new
version. The version goes up when an older Fetch would misread a file, and Fetch refuses files with a
version newer than it knows.

## What an import does

- It **adds** to the bookmarks there are, from the top level down. A folder in the file is joined with the
  one of the same name in the same place, if there is one; the second of two that share a name is
  joined with the second. An exact match goes first, then one that only differs in its spaces, which HTML does
  not keep. Nothing is renamed, moved or deleted.
- What is new goes **last** in its folder, in the file's order. What is there already keeps its place.
- A bookmark is **skipped** when its folder already has one with the same address. The same address in
  another folder is kept, as the file has it there on purpose. Importing a file twice therefore adds
  nothing the second time.
- Only **web addresses** (`http` and `https`) come in. `javascript:`, `data:`, `file:`, `about:`, `place:` and
  the rest are skipped and counted.
- It is **all or nothing**: everything is written in one transaction, and a file that is damaged (JSON),
  not a bookmark file, or too large adds nothing. HTML has no such thing as damaged; what can be read is.

## Limits

A file is untrusted, so an import is bounded. None of this should ever meet a real one.

| Limit | Past it |
| --- | --- |
| 64 MB, or 100,000 folders and bookmarks | The file is refused. |
| 64 levels of folders | What is deeper goes in the 64th. |
| 4,096 characters in a name | The name is cut. |
| 65,536 characters in an address | The bookmark is skipped. |
| 10,000 levels, or 4 million characters in one value (JSON) | The file is refused. |
