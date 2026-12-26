package eu.grupavii.boottruth.autofix

import eu.grupavii.boottruth.diff.ConditionsDiffReport
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Deterministic, format-preserving auto-remediation engine for Spring Boot 3 -> 4 migrations
 * and BootTruth `@Conditional` traps.
 *
 * Defaults to read-only dry-run planning (`options.apply == false`) and never mutates files
 * unless explicitly requested.
 */
public class AutoFixEngine @JvmOverloads constructor(
    private val recipes: List<FixRecipe> = BuiltInFixRecipes.defaults(),
) {

    @JvmOverloads
    public fun plan(
        projectRoot: Path,
        options: AutoFixOptions = AutoFixOptions(),
        diffReport: ConditionsDiffReport? = null,
        diagnostics: BootTruthDiagnosticsInput? = null,
    ): AutoFixPlan {
        val scanned = AutoFixInputs.scanProject(projectRoot)
        val workspace = MutableFixWorkspace(scanned.configFiles + scanned.buildFiles)
        val context = AutoFixContext(
            projectRoot = scanned.projectRoot,
            options = options,
            configFiles = scanned.configFiles,
            buildFiles = scanned.buildFiles,
            hasVersionCatalog = scanned.hasVersionCatalog,
            diffReport = diffReport,
            diagnostics = diagnostics,
        )

        val activeRecipes = selectRecipes(options)
        for (recipe in activeRecipes) {
            recipe.applyTo(workspace, context)
        }

        val rawPatches = workspace.buildPatches()
        val finalPatches = if (options.apply && rawPatches.isNotEmpty()) {
            applyPatchesAtomically(scanned.projectRoot, workspace, rawPatches)
        } else {
            rawPatches
        }

        val advisories = workspace.advisories()
        val skippedConflicts = workspace.skippedConflicts()
        val applied = options.apply && finalPatches.isNotEmpty()
        val agentBrief = AgentRemediationBuilder.buildFromScanned(
            scanned = scanned,
            patches = finalPatches,
            applied = applied,
            advisories = advisories,
            skippedConflicts = skippedConflicts,
            diffReport = diffReport,
            diagnostics = diagnostics,
        )

        return AutoFixPlan(
            projectRoot = scanned.projectRoot.toString(),
            applied = applied,
            patches = finalPatches,
            advisories = advisories,
            skippedConflicts = skippedConflicts,
            agentBrief = agentBrief,
        )
    }

    private fun selectRecipes(options: AutoFixOptions): List<FixRecipe> {
        val base = if (options.enabledRecipeIds.isNotEmpty()) {
            recipes.filter { it.id in options.enabledRecipeIds }
        } else {
            recipes.filter { !it.optInOnly || it.id in options.optInRecipeIds }
        }
        return base.filterNot { it.id in options.excludedRecipeIds }
    }

    private fun applyPatchesAtomically(
        realRoot: Path,
        workspace: MutableFixWorkspace,
        patches: List<FilePatch>,
    ): List<FilePatch> {
        for (patch in patches) {
            val targetPath = workspace.resolveOriginalPath(patch.relativePath)
            require(!Files.isSymbolicLink(targetPath)) {
                "Refusing to overwrite symbolic link: ${patch.relativePath}"
            }
            val realTarget = targetPath.toRealPath(LinkOption.NOFOLLOW_LINKS)
            require(realTarget.startsWith(realRoot)) {
                "Refusing to write outside project root: ${patch.relativePath}"
            }

            val parent = realTarget.parent ?: realRoot
            val tempFile = Files.createTempFile(parent, ".boot-truth-autofix-", ".tmp")
            try {
                Files.writeString(tempFile, patch.patchedContent, StandardCharsets.UTF_8)
                try {
                    Files.move(
                        tempFile,
                        realTarget,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tempFile, realTarget, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(tempFile)
            }
        }

        return patches.map { patch ->
            patch.copy(actions = patch.actions.map { it.copy(status = FixStatus.APPLIED) })
        }
    }
}
