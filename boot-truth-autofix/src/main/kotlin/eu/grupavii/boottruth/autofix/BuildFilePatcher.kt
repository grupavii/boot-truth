package eu.grupavii.boottruth.autofix

/**
 * Format-preserving patcher for Gradle (`build.gradle.kts`, `build.gradle`) and Maven (`pom.xml`)
 * build scripts. Only activated when the user explicitly opts in via `--include-build-files`.
 */
internal object BuildFilePatcher {

    fun hasArtifact(file: ProjectTextFile, artifactId: String): Boolean {
        val uncommented = stripComments(file.content, file.kind)
        val exactArtifactRegex = Regex("""(?<![A-Za-z0-9_.-])${Regex.escape(artifactId)}(?![A-Za-z0-9_.-])""")
        if (exactArtifactRegex.containsMatchIn(uncommented)) return true
        // Also detect Gradle Version Catalog accessor naming (e.g. libs.spring.boot.starter.kafka)
        val catalogStyle = artifactId.replace('-', '.')
        val catalogRegex = Regex("""\blibs\.${Regex.escape(catalogStyle)}(?![A-Za-z0-9_.-])""")
        return catalogRegex.containsMatchIn(uncommented)
    }

    fun addDependency(
        file: ProjectTextFile,
        groupId: String,
        artifactId: String,
        version: String? = null,
    ): PatchResult {
        if (hasArtifact(file, artifactId)) {
            return PatchResult(file.content, changed = false)
        }
        return when (file.kind) {
            ProjectFileKind.GRADLE_KTS -> addGradleDependency(file.content, groupId, artifactId, version, kotlinDsl = true)
            ProjectFileKind.GRADLE_GROOVY -> addGradleDependency(file.content, groupId, artifactId, version, kotlinDsl = false)
            ProjectFileKind.MAVEN_POM -> addMavenDependency(file.content, groupId, artifactId, version)
            else -> PatchResult(file.content, changed = false)
        }
    }

    fun replaceDependency(
        file: ProjectTextFile,
        oldGroupId: String,
        oldArtifactId: String,
        newGroupId: String,
        newArtifactId: String,
        newVersion: String? = null,
    ): PatchResult {
        if (!hasArtifact(file, oldArtifactId)) {
            return PatchResult(file.content, changed = false)
        }
        if (hasArtifact(file, newArtifactId)) {
            return PatchResult(file.content, changed = false)
        }
        return when (file.kind) {
            ProjectFileKind.GRADLE_KTS, ProjectFileKind.GRADLE_GROOVY -> {
                val coordPattern = Regex(
                    """(["'])${Regex.escape(oldGroupId)}:${Regex.escape(oldArtifactId)}(?::[^"']+)?\1""",
                )
                if (!coordPattern.containsMatchIn(file.content)) {
                    return PatchResult(
                        content = file.content,
                        changed = false,
                        conflictReason = "Dependency '$oldArtifactId' is declared via variable or Version Catalog in '${file.relativePath}'; update it manually to '$newGroupId:$newArtifactId'.",
                    )
                }
                val newCoord = if (newVersion != null) "$newGroupId:$newArtifactId:$newVersion" else "$newGroupId:$newArtifactId"
                val updated = coordPattern.replace(file.content) { m ->
                    val q = m.groupValues[1]
                    "$q$newCoord$q"
                }
                PatchResult(updated, changed = updated != file.content)
            }
            ProjectFileKind.MAVEN_POM -> {
                val depRegex = Regex(
                    """(<dependency\b[^>]*>[\s\S]*?<groupId>\s*)${Regex.escape(oldGroupId)}(\s*</groupId>[\s\S]*?<artifactId>\s*)${Regex.escape(oldArtifactId)}(\s*</artifactId>[\s\S]*?</dependency>)""",
                )
                if (!depRegex.containsMatchIn(file.content)) {
                    return PatchResult(file.content, changed = false)
                }
                val updated = depRegex.replace(file.content) { m ->
                    val replacedBlock = "${m.groupValues[1]}$newGroupId${m.groupValues[2]}$newArtifactId${m.groupValues[3]}"
                    if (newVersion != null) {
                        val versionTagRegex = Regex("""(<version>\s*)[^<]+(\s*</version>)""")
                        if (versionTagRegex.containsMatchIn(replacedBlock)) {
                            versionTagRegex.replace(replacedBlock) { vm -> "${vm.groupValues[1]}$newVersion${vm.groupValues[2]}" }
                        } else {
                            replacedBlock
                        }
                    } else {
                        // Drop stale version from the replaced raw library (e.g. flyway-core 10.x)
                        // so Spring Boot BOM manages the new modular starter cleanly.
                        Regex("""(?m)^[ \t]*<version>[^<]*</version>[ \t]*\r?\n?""").replace(replacedBlock, "")
                    }
                }
                PatchResult(updated, changed = updated != file.content)
            }
            else -> PatchResult(file.content, changed = false)
        }
    }

    private fun addGradleDependency(
        content: String,
        groupId: String,
        artifactId: String,
        version: String?,
        kotlinDsl: Boolean,
    ): PatchResult {
        val split = PropertiesPatcher.splitPreservingLines(content)
        val lines = split.lines.toMutableList()
        val depBlockIdx = findTopLevelDependenciesBlock(lines)
            ?: return PatchResult(
                content = content,
                changed = false,
                conflictReason = "No top-level `dependencies { ... }` block found.",
            )

        val closeIdx = findClosingBrace(lines, depBlockIdx)
            ?: return PatchResult(
                content = content,
                changed = false,
                conflictReason = "Could not locate closing brace of `dependencies { ... }` block.",
            )

        val childIndent = detectBlockChildIndent(lines, depBlockIdx, closeIdx)
        val coord = if (version != null) "$groupId:$artifactId:$version" else "$groupId:$artifactId"
        val depLine = if (kotlinDsl) {
            "${childIndent}implementation(\"$coord\")"
        } else {
            "${childIndent}implementation '$coord'"
        }

        lines.add(closeIdx, depLine)
        return PatchResult(
            content = PropertiesPatcher.joinPreservingLines(lines, split.lineEnding, split.trailingNewline),
            changed = true,
        )
    }

    private fun addMavenDependency(
        content: String,
        groupId: String,
        artifactId: String,
        version: String?,
    ): PatchResult {
        val split = PropertiesPatcher.splitPreservingLines(content)
        val lines = split.lines.toMutableList()
        val closingIdx = findProjectDependenciesCloseLine(lines)
            ?: return PatchResult(
                content = content,
                changed = false,
                conflictReason = "No top-level `<dependencies>...</dependencies>` section found in pom.xml.",
            )

        val baseIndent = lines[closingIdx].takeWhile { it == ' ' || it == '\t' }
        val step = if ('\t' in baseIndent) "\t" else "  "
        val depIndent = baseIndent + step
        val fieldIndent = depIndent + step

        val snippet = buildList {
            add("$depIndent<dependency>")
            add("$fieldIndent<groupId>$groupId</groupId>")
            add("$fieldIndent<artifactId>$artifactId</artifactId>")
            if (version != null) {
                add("$fieldIndent<version>$version</version>")
            }
            add("$depIndent</dependency>")
        }
        lines.addAll(closingIdx, snippet)
        return PatchResult(
            content = PropertiesPatcher.joinPreservingLines(lines, split.lineEnding, split.trailingNewline),
            changed = true,
        )
    }

    private fun findTopLevelDependenciesBlock(lines: List<String>): Int? {
        var braceDepth = 0
        for (i in lines.indices) {
            val line = lines[i]
            val trimmed = line.trim()
            if (braceDepth == 0 && Regex("""^dependencies\s*\{""").containsMatchIn(trimmed)) {
                return i
            }
            braceDepth += countCharOutsideStrings(line, '{') - countCharOutsideStrings(line, '}')
            if (braceDepth < 0) braceDepth = 0
        }
        return null
    }

    private fun findClosingBrace(lines: List<String>, startLine: Int): Int? {
        var depth = 0
        for (i in startLine until lines.size) {
            val line = lines[i]
            depth += countCharOutsideStrings(line, '{') - countCharOutsideStrings(line, '}')
            if (depth == 0) {
                return i
            }
        }
        return null
    }

    private fun detectBlockChildIndent(lines: List<String>, startLine: Int, closeLine: Int): String {
        for (i in (startLine + 1) until closeLine) {
            val line = lines[i]
            if (line.trim().isNotEmpty() && !line.trim().startsWith("//")) {
                return line.takeWhile { it == ' ' || it == '\t' }
            }
        }
        return "    "
    }

    private fun findProjectDependenciesCloseLine(lines: List<String>): Int? {
        var ignoredDepth = 0
        var inProjectDependencies = false
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("<!--")) continue
            if ("<dependencyManagement>" in trimmed || "<build>" in trimmed || "<profiles>" in trimmed || "<reporting>" in trimmed) {
                ignoredDepth++
            }
            if ("</dependencyManagement>" in trimmed || "</build>" in trimmed || "</profiles>" in trimmed || "</reporting>" in trimmed) {
                ignoredDepth = (ignoredDepth - 1).coerceAtLeast(0)
                continue
            }
            if (ignoredDepth == 0 && (trimmed == "<dependencies>" || trimmed.startsWith("<dependencies ") || trimmed.startsWith("<dependencies>"))) {
                inProjectDependencies = true
            }
            if (inProjectDependencies && "</dependencies>" in trimmed) {
                return i
            }
        }
        return null
    }

    private fun stripComments(content: String, kind: ProjectFileKind): String = when (kind) {
        ProjectFileKind.MAVEN_POM -> Regex("""<!--[\s\S]*?-->""").replace(content, "")
        ProjectFileKind.GRADLE_KTS, ProjectFileKind.GRADLE_GROOVY -> {
            val noBlock = Regex("""/\*[\s\S]*?\*/""").replace(content, "")
            noBlock.lineSequence().joinToString("\n") { line -> stripLineCommentOutsideStrings(line) }
        }
        else -> content
    }

    private fun stripLineCommentOutsideStrings(line: String): String {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (!inSingle && !inDouble && ch == '/' && i + 1 < line.length && line[i + 1] == '/') {
                return line.substring(0, i)
            }
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle && (i == 0 || line[i - 1] != '\\') -> inDouble = !inDouble
            }
            i++
        }
        return line
    }

    private fun countCharOutsideStrings(line: String, target: Char): Int {
        var count = 0
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (!inSingle && !inDouble && ch == '/' && i + 1 < line.length && line[i + 1] == '/') {
                break
            }
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle && (i == 0 || line[i - 1] != '\\') -> inDouble = !inDouble
                ch == target && !inSingle && !inDouble -> count++
            }
            i++
        }
        return count
    }
}
