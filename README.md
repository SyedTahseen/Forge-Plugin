# Forge

Use GitHub inside Xed-Editor. Sign in, browse your repositories, download them, edit your files, and save your changes back to GitHub.

## Install

1. Download `forge.xed`.
2. Open the file in Xed and approve the install.
3. Open the sidebar and tap **Forge**.

## Get started

1. Sign in with a GitHub access token (it needs the `repo` permission).
2. Pick a repository and tap **Clone** to download it.
3. Edit your files as usual.
4. Open the Git panel to see your changes, then **Commit** and **Push**.

## What you can do

- Browse your repositories, or search for any public one.
- Download releases and files without cloning.
- Check build runs (GitHub Actions), read their logs, and re-run them.
- Switch between several GitHub accounts.
- Manage branches and view your commit history.
- Review changes in a diff viewer with unified and split views.
- Stash changes, create and push tags, and publish releases from a tag.
- Fork a repository, clone your fork, and sync it with the original.
- Read, create, merge and close pull requests, and comment on them.
- Read, create, comment on and close issues.
- Get a warning at sign-in if your token is missing the permissions Forge needs.

## Good to know

- Your sign-in token is saved in Xed's settings and is included in Xed's backups. Keep your backup file private.
- Forge needs the community version of Xed-Editor.
- A big Xed update may need a Forge update too.

## Matching Xed

Forge reuses Xed's own look where Xed exposes it: Xed's icons (GitHub, branch, commit, push, pull, fetch, close, ...),
Xed's translated strings (Cancel, Push, Pull, Changes, History, ...), its input dialog, empty-state screen, cards, tabs
and file icons. Everything is looked up by name with a built-in fallback, so a Xed update that renames or removes a
resource can't crash the plugin.
