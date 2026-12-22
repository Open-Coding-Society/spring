# Spring docs

Architecture guides, deployment notes and design plans for this repository. They stay here, next to
the code they describe, and the OCS Pages site publishes them as readings found through Topics.
Write a document once: GitHub and Pages show the same text.

## Where a document goes

| Location | On Pages |
| --- | --- |
| `docs/<group>/<name>.md` | A reading in the Topics group named after the folder. |
| `docs/<name>.md` | A reading with no group, listed under "More lessons". |
| `docs/<group>/README.md` | Not published. If its first line is `# Group name`, that is the group's name (`docs/ai/` is "AI"); without one the folder name is used ("Calls"). |
| A folder that holds a file named `docs-ignore` | Not published at all. Use it for resources that are not readings, such as SQL scripts and email templates. |

A group folder holds its documents directly, with no folders of Markdown inside it. Folder names use
lowercase letters, digits, `-` and `_`. File names use letters, digits, `.`, `-` and `_`.

## The header

A document starts with a header that reads as a title, a sentence and a short list on GitHub. The
Pages build turns it into the page's front matter, so a document has no `---` front matter of its own:

```markdown
# Title of the reading
One plain-text sentence saying what the reader learns.
- permalink: /spring/<group>/<name>/
- courses: {csa: {week: 4}}

The document continues here and is shared unchanged.
```

- The first line is `# Title`, the document's only single-`#` heading.
- The description is plain text on the lines directly under the title, before the list.
- `permalink` is required, starts with `/spring/` and is unique. Use `/spring/<group>/<short-name>/`, or
  `/spring/<file-name>/` outside a group. Keep it when a file moves, so the published address stays the same.
- `courses` is optional and places the reading in a course week. Leave it out for readings that belong
  only to Topics.
- The first blank line ends the header. The title and description must not contain `{{` or `{%`.

## Links

Write ordinary relative Markdown links. GitHub follows them as they are, and the Pages build rewrites them:

- A link to another document here becomes a link to its Pages page, and keeps the `#anchor`.
- A link to any other file or folder in this repository (source, `api/*.http`, the README) becomes a
  GitHub link at the commit being published.
- A link to a file that does not exist stops the Pages build, with the file and line.

Relative images and relative `href` or `src` in HTML are not supported; use Markdown links. `{{` and `{%`
are shown as text on Pages, so examples that contain them are safe.

## Check a change

With `pages` and `spring` checked out side by side, run this in the pages folder:

```sh
make import-repo-docs IMPORT_PROJECTS="lessons/spring"
```

It lists every group and document it would publish. Every bad header, dead link and duplicate permalink is
reported as `file:line: message` before it stops. Set `SPRING_DOCS_DIR=<path to this folder>` for a checkout elsewhere.
Pages publishes what is on this repository's `master` branch the next time Pages builds; a push here does
not rebuild Pages.

## Move or rename a document

Search the repository for the old path (`README.md`, `AGENTS.md`, `api/*.http`, `application.properties`,
Java comments), update each reference, and run the check above.
