package org.halo.fleet.skills

/** The skill a zip archive holds: its [name], and its [files] with `SKILL.md` first. */
class ArchiveSkill(val name: String, val files: List<PendingFile>)

/**
 * The skill in a zip archive's entries. Its files are at the top level or
 * in a single folder. macOS's `__MACOSX` folder holds only metadata, so it
 * is left out. Fleet's limits are checked before anything is extracted, and
 * every file is read, and so checked, before any is written.
 *
 * @throws SkillProblem when the archive holds no skill Fleet would take.
 * @throws ZipProblem when a file is damaged.
 */
fun archiveSkill(entries: List<ArchiveEntry>): ArchiveSkill {
    var files = entries.filter { !it.path.startsWith("__MACOSX/") }.map { it.path to it }
    val folder = "${files.firstOrNull()?.first?.substringBefore('/')}/"
    if (files.none { it.first == SKILL_FILE } && files.all { it.first.startsWith(folder) }) {
        files = files.map { (path, entry) -> path.removePrefix(folder) to entry }
    }
    val skill = files.find { it.first == SKILL_FILE }
        ?: throw SkillProblem("The archive has no SKILL.md at its top level or in a single folder.")
    val seen = HashSet<String>()
    files.find { !seen.add(it.first) }?.let { throw SkillProblem("The archive has more than one ${it.first}.") }
    if (files.size > SkillLimits.MAX_FILES) throw SkillProblem("A skill can have at most 256 files.")
    files.find { it.second.size > SkillLimits.MAX_FILE_BYTES }?.let {
        throw SkillProblem("${it.first} is larger than 10 MiB, the most a skill file can be.")
    }
    if (files.sumOf { it.second.size } > SkillLimits.MAX_TOTAL_BYTES) {
        throw SkillProblem("The files add up to more than 40 MiB, the most a skill can hold.")
    }
    val ordered = listOf(skill) + files.filter { it !== skill }
    val contents = ordered.map { (path, entry) -> path to entry.read() }
    val name = skillName(String(contents.first().second, Charsets.UTF_8))
    if (name.isEmpty()) throw SkillProblem("SKILL.md has no name in its frontmatter.")
    return ArchiveSkill(name, contents.map { (path, bytes) -> PendingFile(path) { bytes } })
}
