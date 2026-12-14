package com.forge.github

import java.io.ByteArrayOutputStream
import java.io.File
import org.eclipse.jgit.api.CheckoutCommand
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.RebaseCommand
import org.eclipse.jgit.api.RebaseResult
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.api.errors.RefAlreadyExistsException
import org.eclipse.jgit.api.errors.StashApplyFailureException
import org.eclipse.jgit.diff.DiffAlgorithm
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.Edit
import org.eclipse.jgit.diff.RawText
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.RepositoryState
import org.eclipse.jgit.revplot.PlotCommitList
import org.eclipse.jgit.revplot.PlotLane
import org.eclipse.jgit.revplot.PlotWalk
import org.eclipse.jgit.revwalk.RevSort
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.treewalk.AbstractTreeIterator
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.treewalk.filter.PathFilter

enum class ChangeKind(val letter: String) {
    ADDED("A"),
    MODIFIED("M"),
    DELETED("D"),
    RENAMED("R"),
    UNTRACKED("U"),
    CONFLICTING("!"),
}

enum class LineDiffKind {
    ADDED,
    MODIFIED,
    DELETED,
}

data class FileChange(val path: String, val absolutePath: String, val kind: ChangeKind)

data class BranchInfo(val name: String, val isCurrent: Boolean, val isRemote: Boolean)

data class CommitInfo(
    val hash: String,
    val author: String,
    val date: Long,
    val message: String,
    val parents: List<String>,
    val lane: Int,
    val refs: List<String>,
)

data class TagInfo(val name: String, val hash: String, val message: String?)

data class StashInfo(val index: Int, val message: String, val time: Long)

data class RepoStatus(
    val branch: String,
    val ahead: Int,
    val behind: Int,
    val changes: List<FileChange>,
    val state: String?,
    val unpublished: Boolean = false,
)

data class OpResult(val ok: Boolean, val message: String)

enum class ResetMode(val label: String, val hint: String, internal val type: ResetCommand.ResetType) {
    Soft("Soft", "Moves the branch only. The changes of the removed commits stay staged.", ResetCommand.ResetType.SOFT),
    Mixed("Mixed", "Moves the branch. The changes of the removed commits stay in your files, unstaged.", ResetCommand.ResetType.MIXED),
    Hard("Hard", "Moves the branch and deletes everything after this commit, including uncommitted work.", ResetCommand.ResetType.HARD),
}

internal object GitOps {
    private const val ORIGIN = Constants.DEFAULT_REMOTE_NAME
    private const val HISTORY_LIMIT = 400
    private const val DIFF_CHAR_LIMIT = 300_000

    fun status(dir: File): RepoStatus =
        Git.open(dir).use { git ->
            val repo = git.repository
            val st = git.status().call()
            val seen = HashSet<String>()
            val list = ArrayList<FileChange>()

            fun add(paths: Collection<String>, kind: ChangeKind) {
                for (p in paths) if (seen.add(p)) list.add(FileChange(p, File(dir, p).absolutePath, kind))
            }
            add(st.conflicting, ChangeKind.CONFLICTING)
            add(st.added, ChangeKind.ADDED)
            add(st.changed, ChangeKind.MODIFIED)
            add(st.modified, ChangeKind.MODIFIED)
            add(st.removed, ChangeKind.DELETED)
            add(st.missing, ChangeKind.DELETED)
            add(st.untracked, ChangeKind.UNTRACKED)
            list.sortBy { it.path.lowercase() }

            val (ahead, behind) = aheadBehind(repo)
            val state =
                when (repo.repositoryState) {
                    RepositoryState.SAFE -> null
                    else -> repo.repositoryState.description
                }
            RepoStatus(currentBranch(repo), ahead, behind, list, state, unpublished = isUnpublished(repo))
        }

    private fun currentBranch(repo: Repository): String {
        val full = repo.fullBranch ?: return "HEAD"
        return if (full.startsWith(Constants.R_HEADS)) full.removePrefix(Constants.R_HEADS) else full.take(7)
    }

    private fun isUnpublished(repo: Repository): Boolean {
        val full = repo.fullBranch ?: return false
        if (!full.startsWith(Constants.R_HEADS)) return false
        if (repo.config.getString("remote", ORIGIN, "url") == null) return false
        val branch = full.removePrefix(Constants.R_HEADS)
        return repo.findRef("${Constants.R_REMOTES}$ORIGIN/$branch") == null
    }

    private fun aheadBehind(repo: Repository): Pair<Int, Int> {
        val full = repo.fullBranch ?: return 0 to 0
        if (!full.startsWith(Constants.R_HEADS)) return 0 to 0
        val branch = full.removePrefix(Constants.R_HEADS)
        val local = repo.findRef(Constants.R_HEADS + branch) ?: return 0 to 0
        val remote = repo.findRef("${Constants.R_REMOTES}$ORIGIN/$branch") ?: return 0 to 0
        return RevWalk(repo).use { walk ->
            val l = walk.parseCommit(local.objectId)
            val r = walk.parseCommit(remote.objectId)
            walk.markStart(l)
            walk.markUninteresting(r)
            val ahead = walk.count()
            walk.reset()
            walk.markStart(r)
            walk.markUninteresting(l)
            val behind = walk.count()
            ahead to behind
        }
    }

    fun lastCommitMessage(dir: File): String? =
        runCatching {
                Git.open(dir).use { git -> git.log().setMaxCount(1).call().firstOrNull()?.fullMessage?.trim() }
            }
            .getOrNull()

    fun commit(
        dir: File,
        all: List<FileChange>,
        selected: List<FileChange>,
        message: String,
        amend: Boolean,
        name: String,
        email: String,
    ): String {
        GitIntegration.useMainAsInitialBranch(dir)
        return Git.open(dir).use { git ->
            val keep = selected.map { it.path }.toSet()
            val repoState = git.repository.repositoryState
            if (repoState == RepositoryState.MERGING || repoState == RepositoryState.MERGING_RESOLVED) {
                val st = git.status().call()
                val left = (st.added + st.changed + st.removed + st.conflicting).filter { it !in keep }
                if (left.isNotEmpty()) {
                    throw FriendlyException(
                        "A merge commit must include every merged file. Also select: ${left.take(4).joinToString(", ")}"
                    )
                }
            }
            for (c in all) {
                if (c.path !in keep) {
                    runCatching { git.reset().addPath(c.path).call() }
                        .onFailure { runCatching { git.rm().setCached(true).addFilepattern(c.path).call() } }
                }
            }
            for (c in selected) {
                when (c.kind) {
                    ChangeKind.DELETED -> git.rm().addFilepattern(c.path).call()
                    ChangeKind.CONFLICTING -> {
                        if (hasConflictMarkers(File(c.absolutePath))) {
                            throw FriendlyException("${c.path} still has merge conflict markers. Resolve them first.")
                        }
                        git.add().addFilepattern(c.path).call()
                    }
                    else -> git.add().addFilepattern(c.path).call()
                }
            }
            val cmd = git.commit().setMessage(message).setAmend(amend).setCommitter(name, email).setSign(false)
            if (!amend) cmd.setAuthor(name, email)
            val c = cmd.call()
            c.name.take(7)
        }
    }

    private fun hasConflictMarkers(file: File): Boolean =
        runCatching { file.useLines { lines -> lines.any { it.startsWith("<<<<<<<") } } }.getOrDefault(false)

    fun discard(dir: File, change: FileChange) {
        Git.open(dir).use { git ->
            when (change.kind) {
                ChangeKind.UNTRACKED -> File(change.absolutePath).delete()
                ChangeKind.ADDED -> git.rm().addFilepattern(change.path).call()
                ChangeKind.CONFLICTING -> {
                    git.checkout().addPath(change.path).setStage(CheckoutCommand.Stage.OURS).call()
                    git.add().addFilepattern(change.path).call()
                }
                else -> git.checkout().setStartPoint(Constants.HEAD).addPath(change.path).call()
            }
        }
    }

    fun abortMerge(dir: File) {
        Git.open(dir).use { git ->
            if (git.repository.repositoryState.name.startsWith("REBASING")) {
                git.rebase().setOperation(RebaseCommand.Operation.ABORT).call()
            } else {
                git.reset().setMode(ResetCommand.ResetType.HARD).call()
            }
        }
    }

    fun push(dir: File, force: Boolean, creds: CredentialsProvider, monitor: ProgressMonitor): OpResult =
        Git.open(dir).use { git ->
            val ref = git.repository.fullBranch
            if (ref == null || !ref.startsWith(Constants.R_HEADS)) {
                throw FriendlyException("Switch to a branch before pushing.")
            }
            val branch = ref.removePrefix(Constants.R_HEADS)
            val results =
                git.push()
                    .setRemote(ORIGIN)
                    .add(ref)
                    .setForce(force)
                    .setCredentialsProvider(creds)
                    .setProgressMonitor(monitor)
                    .call()

            val problems = ArrayList<String>()
            var anyPushed = false
            for (r in results) {
                for (u in r.remoteUpdates) {
                    when (u.status) {
                        RemoteRefUpdate.Status.OK -> anyPushed = true
                        RemoteRefUpdate.Status.UP_TO_DATE -> {}
                        RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD ->
                            problems += "GitHub has newer commits on $branch. Pull first, or use force push."
                        RemoteRefUpdate.Status.REJECTED_REMOTE_CHANGED ->
                            problems += "The remote branch changed while pushing. Fetch and try again."
                        RemoteRefUpdate.Status.REJECTED_OTHER_REASON -> {
                            val why = u.message.orEmpty()
                            problems +=
                                if (why.contains("workflow", ignoreCase = true) && why.contains("scope", ignoreCase = true)) {
                                    "GitHub won't let this token change files in .github/workflows. " +
                                        "Sign out of Forge and sign in again (sign-in now asks for the 'workflow' permission). " +
                                        "With a fine-grained token, set Workflows to 'Read and write'."
                                } else {
                                    "Rejected by GitHub${if (why.isNotBlank()) ": $why" else ""}"
                                }
                        }
                        else -> problems += "${u.remoteName}: ${u.status}${u.message?.let { " ($it)" }.orEmpty()}"
                    }
                }
            }
            if (problems.isEmpty()) runCatching { ensureUpstream(git.repository) }
            when {
                problems.isNotEmpty() -> OpResult(false, problems.joinToString("\n"))
                anyPushed -> OpResult(true, "Pushed $branch")
                else -> OpResult(true, "Everything is already up to date")
            }
        }

    fun ensureUpstream(dir: File) {
        Git.open(dir).use { ensureUpstream(it.repository) }
    }

    private fun ensureUpstream(repo: Repository) {
        val full = repo.fullBranch ?: return
        if (!full.startsWith(Constants.R_HEADS)) return
        val branch = full.removePrefix(Constants.R_HEADS)
        val config = repo.config
        if (config.getString("remote", ORIGIN, "url") == null) return
        if (!config.getString("branch", branch, "merge").isNullOrBlank()) return
        if (repo.findRef("${Constants.R_REMOTES}$ORIGIN/$branch") == null) return
        config.setString("branch", branch, "remote", ORIGIN)
        config.setString("branch", branch, "merge", Constants.R_HEADS + branch)
        config.save()
    }

    fun fetch(dir: File, creds: CredentialsProvider, monitor: ProgressMonitor): String =
        Git.open(dir).use { git ->
            val r =
                git.fetch()
                    .setRemote(ORIGIN)
                    .setRemoveDeletedRefs(true)
                    .setCredentialsProvider(creds)
                    .setProgressMonitor(monitor)
                    .call()
            val n = r.trackingRefUpdates.size
            if (n == 0) "Already up to date" else "Fetched $n update${if (n == 1) "" else "s"}"
        }

    fun branches(dir: File): List<BranchInfo> =
        Git.open(dir).use { git ->
            val repo = git.repository
            val current = currentBranch(repo)
            val locals =
                git.branchList().call().map { Repository.shortenRefName(it.name) }.sortedBy { it.lowercase() }
            val remotes =
                git.branchList()
                    .setListMode(ListBranchCommand.ListMode.REMOTE)
                    .call()
                    .map { Repository.shortenRefName(it.name) }
                    .filter { !it.endsWith("/HEAD") }
                    .filter { it.removePrefix("$ORIGIN/") !in locals }
                    .sortedBy { it.lowercase() }
            locals.map { BranchInfo(it, it == current, false) } + remotes.map { BranchInfo(it, false, true) }
        }

    private inline fun <T> friendlyCheckout(block: () -> T): T =
        try {
            block()
        } catch (e: CheckoutConflictException) {
            val files = e.conflictingPaths.take(4).joinToString(", ")
            throw FriendlyException("You have local changes in $files. Commit, stash or discard them first.")
        }

    fun checkout(dir: File, name: String, remote: Boolean) {
        Git.open(dir).use { git ->
            friendlyCheckout {
                if (remote) {
                    val local = name.removePrefix("$ORIGIN/")
                    git.checkout()
                        .setCreateBranch(true)
                        .setName(local)
                        .setStartPoint(name)
                        .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                        .call()
                } else {
                    git.checkout().setName(name).call()
                }
            }
        }
    }

    fun createBranch(dir: File, name: String, base: String) {
        if (!Repository.isValidRefName(Constants.R_HEADS + name)) {
            throw FriendlyException("\"$name\" is not a valid branch name.")
        }
        Git.open(dir).use { git ->
            val start = if (base.startsWith("$ORIGIN/")) base else Constants.R_HEADS + base
            friendlyCheckout { git.checkout().setCreateBranch(true).setName(name).setStartPoint(start).call() }
        }
    }

    fun renameBranch(dir: File, old: String, new: String) {
        if (!Repository.isValidRefName(Constants.R_HEADS + new)) {
            throw FriendlyException("\"$new\" is not a valid branch name.")
        }
        Git.open(dir).use { git -> git.branchRename().setOldName(old).setNewName(new).call() }
    }

    fun deleteBranch(dir: File, name: String) {
        Git.open(dir).use { git -> git.branchDelete().setBranchNames(name).setForce(true).call() }
    }

    fun <T> withIdentity(dir: File, repo: Repository, block: () -> T): T {
        val (name, email) = GithubManager.identityFor(dir)
        val cfg = repo.config
        val setName = cfg.getString("user", null, "name").isNullOrBlank()
        val setEmail = cfg.getString("user", null, "email").isNullOrBlank()
        if (setName) cfg.setString("user", null, "name", name)
        if (setEmail) cfg.setString("user", null, "email", email)
        if (setName || setEmail) cfg.save()
        try {
            return block()
        } finally {
            if (setName) cfg.unset("user", null, "name")
            if (setEmail) cfg.unset("user", null, "email")
            if (setName || setEmail) cfg.save()
        }
    }

    fun merge(dir: File, name: String): OpResult =
        Git.open(dir).use { git ->
            val id = git.repository.resolve(name) ?: throw FriendlyException("Branch \"$name\" was not found.")
            val r = withIdentity(dir, git.repository) { git.merge().include(id).call() }
            when {
                r.mergeStatus.isSuccessful -> OpResult(true, "Merged $name (${r.mergeStatus})")
                r.conflicts != null ->
                    OpResult(
                        false,
                        "Merge has conflicts in ${r.conflicts.size} file(s). Resolve them in the editor, then commit.",
                    )
                r.failingPaths != null ->
                    OpResult(
                        false,
                        "Local changes in ${r.failingPaths.keys.take(4).joinToString(", ")} would be overwritten. Commit or discard them first.",
                    )
                else -> OpResult(false, "Merge failed: ${r.mergeStatus}")
            }
        }

    fun rebase(dir: File, name: String): OpResult =
        Git.open(dir).use { git ->
            val r = withIdentity(dir, git.repository) { git.rebase().setUpstream(name).call() }
            if (r.status.isSuccessful) {
                OpResult(true, "Rebased onto $name")
            } else if (r.status == RebaseResult.Status.UNCOMMITTED_CHANGES) {
                OpResult(false, "You have uncommitted changes. Commit or discard them first.")
            } else {
                runCatching { git.rebase().setOperation(RebaseCommand.Operation.ABORT).call() }
                OpResult(false, "Rebase hit conflicts (${r.status}) and was cancelled. Nothing changed. Try merge instead.")
            }
        }

    fun revert(dir: File, hash: String): OpResult =
        Git.open(dir).use { git ->
            val repo = git.repository
            val id = repo.resolve(hash) ?: throw FriendlyException("That commit was not found.")
            val commit = RevWalk(repo).use { it.parseCommit(id) }
            if (commit.parentCount > 1) throw FriendlyException("This is a merge commit, which can't be reverted here.")
            if (repo.repositoryState != RepositoryState.SAFE) {
                throw FriendlyException("Finish or abort the merge / rebase in progress first.")
            }
            if (git.status().call().hasUncommittedChanges()) {
                throw FriendlyException("You have uncommitted changes. Commit or discard them first.")
            }
            val head = repo.resolve(Constants.HEAD) ?: throw FriendlyException("There is nothing to revert yet.")

            withIdentity(dir, repo) {
                if (git.revert().include(commit).call() != null) {
                    OpResult(true, "Reverted ${hash.take(7)}")
                } else {
                    git.reset().setMode(ResetCommand.ResetType.HARD).setRef(head.name).call()
                    runCatching { repo.writeRevertHead(null) }
                    OpResult(false, "Reverting ${hash.take(7)} conflicts with later changes, so it was cancelled. Nothing changed.")
                }
            }
        }

    fun reset(dir: File, hash: String, mode: ResetMode): OpResult =
        Git.open(dir).use { git ->
            val id = git.repository.resolve(hash) ?: throw FriendlyException("That commit was not found.")
            git.reset().setRef(id.name).setMode(mode.type).call()
            OpResult(true, "Reset to ${hash.take(7)} (${mode.label})")
        }

    fun isOnRemote(dir: File, hash: String): Boolean =
        runCatching {
                Git.open(dir).use { git ->
                    val repo = git.repository
                    val id = repo.resolve(hash)
                    if (id == null) {
                        false
                    } else {
                        RevWalk(repo).use { walk ->
                            val c = walk.parseCommit(id)
                            repo.refDatabase.getRefsByPrefix(Constants.R_REMOTES).any { ref ->
                                val tip = ref.objectId
                                tip != null && !ref.name.endsWith("/HEAD") && walk.isMergedInto(c, walk.parseCommit(tip))
                            }
                        }
                    }
                }
            }
            .getOrDefault(false)

    fun log(dir: File): List<CommitInfo> =
        Git.open(dir).use { git ->
            val repo = git.repository
            val refNames = HashMap<String, MutableList<String>>()
            val tips = ArrayList<ObjectId>()
            for (prefix in listOf(Constants.R_HEADS, Constants.R_REMOTES)) {
                for (ref in repo.refDatabase.getRefsByPrefix(prefix)) {
                    val short = Repository.shortenRefName(ref.name)
                    if (short.endsWith("/HEAD")) continue
                    val id = ref.objectId ?: continue
                    tips.add(id)
                    refNames.getOrPut(id.name) { mutableListOf() }.add(short)
                }
            }
            val head = repo.resolve(Constants.HEAD) ?: return@use emptyList()
            tips.add(head)

            PlotWalk(repo).use { walk ->
                walk.sort(RevSort.COMMIT_TIME_DESC)
                walk.sort(RevSort.TOPO)
                for (id in tips.distinct()) runCatching { walk.markStart(walk.parseCommit(id)) }

                val list = PlotCommitList<PlotLane>()
                list.source(walk)
                list.fillTo(HISTORY_LIMIT)

                buildList {
                    for (c in list) {
                        add(
                            CommitInfo(
                                hash = c.name,
                                author = c.authorIdent?.name.orEmpty(),
                                date = c.commitTime.toLong() * 1000,
                                message = c.shortMessage,
                                parents = c.parents.map { it.name },
                                lane = c.lane?.position ?: 0,
                                refs = refNames[c.name].orEmpty(),
                            )
                        )
                    }
                }
            }
        }

    private val chunks = Regex("\\d+|\\D+")

    private fun naturalCompare(a: String, b: String): Int {
        val x = chunks.findAll(a).map { it.value }.toList()
        val y = chunks.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]
            val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) p.toBigInteger().compareTo(q.toBigInteger()) else p.compareTo(q)
            if (c != 0) return c
        }
        return x.size - y.size
    }

    fun tags(dir: File): List<TagInfo> =
        Git.open(dir).use { git ->
            val repo = git.repository
            RevWalk(repo).use { walk ->
                git.tagList()
                    .call()
                    .map { ref ->
                        val peeled = repo.refDatabase.peel(ref)
                        val annotated = peeled.peeledObjectId != null
                        val target = peeled.peeledObjectId ?: ref.objectId
                        val message =
                            if (annotated) runCatching { walk.parseTag(ref.objectId).fullMessage.trim() }.getOrNull() else null
                        TagInfo(Repository.shortenRefName(ref.name), target.name.take(7), message?.takeIf { it.isNotBlank() })
                    }
                    .sortedWith { a, b -> naturalCompare(b.name, a.name) }
            }
        }

    fun createTag(dir: File, name: String, message: String, taggerName: String, taggerEmail: String) {
        if (!Repository.isValidRefName(Constants.R_TAGS + name)) {
            throw FriendlyException("\"$name\" is not a valid tag name.")
        }
        Git.open(dir).use { git ->
            if (git.repository.resolve(Constants.HEAD) == null) throw FriendlyException("Commit something before creating a tag.")
            val cmd = git.tag().setName(name).setSigned(false)
            if (message.isNotBlank()) {
                cmd.setAnnotated(true).setMessage(message).setTagger(PersonIdent(taggerName, taggerEmail))
            } else {
                cmd.setAnnotated(false)
            }
            try {
                cmd.call()
            } catch (e: RefAlreadyExistsException) {
                throw FriendlyException("A tag named \"$name\" already exists.")
            }
        }
    }

    fun deleteTag(dir: File, name: String) {
        Git.open(dir).use { git -> git.tagDelete().setTags(name).call() }
    }

    fun pushTag(dir: File, name: String, delete: Boolean, creds: CredentialsProvider, monitor: ProgressMonitor): OpResult =
        Git.open(dir).use { git ->
            val ref = Constants.R_TAGS + name
            val spec = if (delete) RefSpec(":$ref") else RefSpec("$ref:$ref")
            val results =
                git.push().setRemote(ORIGIN).setRefSpecs(spec).setCredentialsProvider(creds).setProgressMonitor(monitor).call()
            val problems =
                results
                    .flatMap { it.remoteUpdates }
                    .filter { it.status != RemoteRefUpdate.Status.OK && it.status != RemoteRefUpdate.Status.UP_TO_DATE }
                    .map {
                        when (it.status) {
                            RemoteRefUpdate.Status.NON_EXISTING -> "The tag $name is not on GitHub."
                            RemoteRefUpdate.Status.REJECTED_OTHER_REASON,
                            RemoteRefUpdate.Status.REJECTED_REMOTE_CHANGED,
                            RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD ->
                                "GitHub rejected the tag${it.message?.let { m -> ": $m" }.orEmpty()}"
                            else -> "${it.remoteName}: ${it.status}${it.message?.let { m -> " ($m)" }.orEmpty()}"
                        }
                    }
            if (problems.isEmpty()) {
                OpResult(true, if (delete) "Deleted $name on GitHub" else "Pushed tag $name")
            } else {
                OpResult(false, problems.joinToString("\n"))
            }
        }

    fun stashes(dir: File): List<StashInfo> =
        Git.open(dir).use { git ->
            git.stashList().call().mapIndexed { i, c ->
                StashInfo(i, c.fullMessage.trim().lineSequence().firstOrNull().orEmpty(), c.commitTime.toLong() * 1000)
            }
        }

    fun stash(dir: File, message: String, includeUntracked: Boolean): OpResult =
        Git.open(dir).use { git ->
            if (git.repository.resolve(Constants.HEAD) == null) {
                throw FriendlyException("Commit something first. There is nothing to stash on top of yet.")
            }
            val cmd = git.stashCreate().setIncludeUntracked(includeUntracked)
            if (message.isNotBlank()) {
                cmd.setWorkingDirectoryMessage(message.trim().replace("'", "''").replace("{", "'{'").replace("}", "'}'"))
            }
            if (cmd.call() == null) OpResult(false, "There are no local changes to stash.") else OpResult(true, "Changes stashed")
        }

    fun applyStash(dir: File, index: Int, drop: Boolean): OpResult =
        Git.open(dir).use { git ->
            try {
                git.stashApply().setStashRef("stash@{$index}").call()
            } catch (e: StashApplyFailureException) {
                throw FriendlyException("This stash conflicts with your current changes. Commit or discard them first.")
            } catch (e: CheckoutConflictException) {
                throw FriendlyException("This stash conflicts with your current changes. Commit or discard them first.")
            }
            if (drop) git.stashDrop().setStashRef(index).call()
            OpResult(true, if (drop) "Applied and removed the stash" else "Applied the stash")
        }

    fun dropStash(dir: File, index: Int) {
        Git.open(dir).use { git -> git.stashDrop().setStashRef(index).call() }
    }

    fun fullMessage(dir: File, hash: String): String =
        Git.open(dir).use { git ->
            RevWalk(git.repository).use { walk -> walk.parseCommit(git.repository.resolve(hash)).fullMessage.trim() }
        }

    fun commitChanges(dir: File, hash: String): List<FileChange> =
        Git.open(dir).use { git ->
            val repo = git.repository
            val (oldTree, newTree) = commitTrees(repo, hash)
            git.diff().setOldTree(oldTree).setNewTree(newTree).setShowNameAndStatusOnly(true).call().map { e ->
                val (path, kind) =
                    when (e.changeType) {
                        DiffEntry.ChangeType.ADD -> e.newPath to ChangeKind.ADDED
                        DiffEntry.ChangeType.COPY -> e.newPath to ChangeKind.ADDED
                        DiffEntry.ChangeType.DELETE -> e.oldPath to ChangeKind.DELETED
                        DiffEntry.ChangeType.RENAME -> e.newPath to ChangeKind.RENAMED
                        else -> e.newPath to ChangeKind.MODIFIED
                    }
                FileChange(path, File(dir, path).absolutePath, kind)
            }
        }

    fun diff(dir: File, path: String, hash: String?): String =
        Git.open(dir).use { git ->
            val repo = git.repository
            ByteArrayOutputStream().use { out ->
                DiffFormatter(out).use { fmt ->
                    fmt.setRepository(repo)
                    fmt.pathFilter = PathFilter.create(path)
                    val (oldTree, newTree) = if (hash != null) commitTrees(repo, hash) else workingTrees(repo)
                    for (entry in fmt.scan(oldTree, newTree)) fmt.format(entry)
                }
                val text = out.toString(Charsets.UTF_8.name())
                when {
                    text.isBlank() -> "No changes"
                    text.length > DIFF_CHAR_LIMIT -> text.take(DIFF_CHAR_LIMIT) + "\n… diff truncated"
                    else -> text
                }
            }
        }

    private fun workingTrees(repo: Repository): Pair<AbstractTreeIterator, AbstractTreeIterator> {
        val headTree = repo.resolve(Constants.HEAD + "^{" + Constants.TYPE_TREE + "}")
        val old: AbstractTreeIterator =
            if (headTree != null) CanonicalTreeParser().apply { reset(repo.newObjectReader(), headTree) }
            else EmptyTreeIterator()
        return old to FileTreeIterator(repo)
    }

    private fun commitTrees(repo: Repository, hash: String): Pair<AbstractTreeIterator, AbstractTreeIterator> =
        RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(repo.resolve(hash))
            val old: AbstractTreeIterator =
                if (commit.parentCount > 0) {
                    val parent = walk.parseCommit(commit.getParent(0).id)
                    CanonicalTreeParser().apply { reset(repo.newObjectReader(), parent.tree.id) }
                } else EmptyTreeIterator()
            val new = CanonicalTreeParser().apply { reset(repo.newObjectReader(), commit.tree.id) }
            old to new
        }

    fun lineDiffs(dir: File, relativePath: String, bufferText: String): Map<Int, LineDiffKind> =
        Git.open(dir).use { git ->
            val repo = git.repository
            val old = headText(repo, relativePath)
            val new = RawText(bufferText.toByteArray(Charsets.UTF_8))
            val out = HashMap<Int, LineDiffKind>()
            val algo = DiffAlgorithm.getAlgorithm(DiffAlgorithm.SupportedAlgorithm.HISTOGRAM)
            for (edit in algo.diff(RawTextComparator.DEFAULT, old, new)) {
                when (edit.type) {
                    Edit.Type.INSERT -> for (i in edit.beginB until edit.endB) out[i] = LineDiffKind.ADDED
                    Edit.Type.REPLACE -> for (i in edit.beginB until edit.endB) out[i] = LineDiffKind.MODIFIED
                    Edit.Type.DELETE -> out[edit.beginB] = LineDiffKind.DELETED
                    else -> {}
                }
            }
            out
        }

    private fun headText(repo: Repository, relativePath: String): RawText {
        val head = repo.resolve(Constants.HEAD) ?: return RawText.EMPTY_TEXT
        return RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(head)
            TreeWalk.forPath(repo, relativePath, commit.tree)?.use { tw -> RawText(repo.open(tw.getObjectId(0)).bytes) }
                ?: RawText.EMPTY_TEXT
        }
    }
}
