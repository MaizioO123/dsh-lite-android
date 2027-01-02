package com.dshlite.preview

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Project folders live under the existing workspace bind:
 *
 *   files/userdata/workspace/projects/<name>  <->  /root/workspace/projects/<name>
 *
 * There is no additional bind mount and no backup format change: the project
 * area is part of the normal workspace, so DataBackup, SAF import/export and
 * the sandbox's /root/workspace grant already cover it.
 *
 * DSH owns every Workspace record. This helper never writes workspace.json; it
 * only creates directories, imports files and renames folders that no Workspace
 * references. Registry lookups are read-only and fail closed.
 */
object Projects {
    const val NAME = "projects"
    const val GUEST_ROOT = "/root/workspace/projects"
    private const val MAX_WORKSPACE_JSON_BYTES = 16L * 1024 * 1024
    private const val MAX_NAME_CHARS = 80
    private const val MAX_NAME_BYTES = 200

    data class Info(
        val name: String,
        val guestPath: String,
        val workspaceTitle: String?,
        val registered: Boolean,
    )

    sealed interface Registry {
        /** workspace.json does not exist yet (DSH never initialized a Workspace). */
        object Missing : Registry

        /** workspace.json exists but cannot be trusted for path ownership decisions. */
        object Unreadable : Registry

        /** Normalized guest path to Workspace title (may be empty). */
        data class Loaded(val entries: Map<String, String>) : Registry
    }

    fun rootDir(workspaceDir: File): File = File(workspaceDir, NAME)

    fun guestPath(name: String): String = "$GUEST_ROOT/$name"

    /** Returns a user-facing error message, or null when the trimmed name is valid. */
    fun validateName(rawName: String): String? {
        val name = rawName.trim()
        if (name.isEmpty()) return "项目名不能为空"
        if (name == "." || name == "..") return "项目名不能是 . 或 .."
        if (name.any { it == '/' || it == '\\' }) return "项目名不能包含 / 或 \\"
        if (name.any { it.code < 0x20 || it.code == 0x7f }) return "项目名不能包含控制字符"
        if (name.startsWith(".l2s.")) return "项目名不能以 .l2s. 开头"
        if (name.length > MAX_NAME_CHARS) return "项目名过长（最多 $MAX_NAME_CHARS 个字符）"
        if (name.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) return "项目名过长"
        return null
    }

    fun list(workspaceDir: File, dshDir: File): List<Info> {
        val root = rootDir(workspaceDir)
        val entries = (registry(dshDir) as? Registry.Loaded)?.entries ?: emptyMap()
        val dirs = root.listFiles()
            ?.filter { isRealDirectory(it) }
            ?.sortedBy { it.name }
            ?: return emptyList()
        return dirs.map { info(it.name, entries) }
    }

    fun create(workspaceDir: File, dshDir: File, rawName: String): Info {
        val name = rawName.trim()
        validateName(name)?.let { throw IllegalArgumentException(it) }
        val root = rootDir(workspaceDir)
        if (!Files.exists(root.toPath(), LinkOption.NOFOLLOW_LINKS) && !root.mkdirs()) {
            throw IllegalStateException("无法创建项目根目录")
        }
        if (!isRealDirectory(root)) {
            throw IllegalStateException("项目根目录不可用：${root.absolutePath}")
        }
        if (conflict(root, name, null)) throw IllegalArgumentException("同名项目已存在")
        val dir = File(root, name)
        if (!dir.mkdir()) {
            throw IllegalStateException("无法创建项目目录：$name")
        }
        val entries = (registry(dshDir) as? Registry.Loaded)?.entries ?: emptyMap()
        return info(name, entries)
    }

    /**
     * Rename an unregistered project directory. Registered projects (or an
     * unreadable registry) are refused; callers must send those users to the
     * official UI instead of moving the directory out from under Workspace.
     */
    fun rename(workspaceDir: File, dshDir: File, oldName: String, rawNewName: String): Info {
        val newName = rawNewName.trim()
        validateName(newName)?.let { throw IllegalArgumentException(it) }
        val root = rootDir(workspaceDir)
        if (!isRealDirectory(root)) throw IllegalStateException("项目根目录不可用")
        val old = File(root, oldName)
        if (!isRealDirectory(old)) throw IllegalStateException("项目不存在或不是普通目录：$oldName")
        val reg = registry(dshDir)
        val entries = when (reg) {
            is Registry.Loaded -> reg.entries
            Registry.Missing -> emptyMap()
            Registry.Unreadable -> throw IllegalStateException(
                "无法读取 workspace.json，已拒绝重命名项目目录（以免破坏已添加的 Workspace）"
            )
        }
        if (newName == oldName) return info(oldName, entries)
        val guest = normalizePath(guestPath(oldName))
        if (entries.containsKey(guest)) {
            throw IllegalStateException(
                "该项目已添加到 DSH Workspace，请在官方 UI 中重命名标题；设置页不会修改已注册项目的目录名"
            )
        }
        if (conflict(root, newName, oldName)) throw IllegalArgumentException("同名项目已存在")
        val target = File(root, newName)
        try {
            Files.move(old.toPath(), target.toPath())
        } catch (e: Exception) {
            throw IllegalStateException("重命名失败，目录保持原名：${e.message ?: e.javaClass.simpleName}", e)
        }
        return info(newName, entries)
    }

    /** Read-only Workspace registry view used to label and protect projects. */
    fun registry(dshDir: File): Registry {
        val file = File(dshDir, "storages/workspace.json")
        if (!Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return Registry.Missing
        if (!file.isFile || file.length() > MAX_WORKSPACE_JSON_BYTES) return Registry.Unreadable
        return try {
            val doc = JSONObject(file.readText(Charsets.UTF_8))
            val tables = doc.optJSONObject("tables") ?: return Registry.Unreadable
            val workspaces = tables.optJSONObject("workspaces") ?: return Registry.Unreadable
            val environments = tables.optJSONObject("environments") ?: return Registry.Unreadable
            val titlesByEnv = HashMap<String, String>()
            val wsKeys = workspaces.keys()
            while (wsKeys.hasNext()) {
                val record = workspaces.optJSONObject(wsKeys.next()) ?: continue
                val envId = record.optString("defaultEnvironmentId", "")
                if (envId.isNotEmpty()) {
                    titlesByEnv.putIfAbsent(envId, record.optString("title", ""))
                }
            }
            val entries = LinkedHashMap<String, String>()
            val envKeys = environments.keys()
            while (envKeys.hasNext()) {
                val envId = envKeys.next()
                val env = environments.optJSONObject(envId) ?: continue
                val resources = env.optJSONArray("resources") ?: continue
                for (i in 0 until resources.length()) {
                    val path = resources.optJSONObject(i)?.optString("path", "") ?: continue
                    if (path.isEmpty()) continue
                    entries.putIfAbsent(normalizePath(path), titlesByEnv[envId] ?: "")
                }
            }
            Registry.Loaded(entries)
        } catch (_: Exception) {
            Registry.Unreadable
        }
    }

    private fun info(name: String, entries: Map<String, String>): Info {
        val guest = guestPath(name)
        val title = entries[normalizePath(guest)]
        return Info(
            name = name,
            guestPath = guest,
            workspaceTitle = title?.takeIf { it.isNotEmpty() },
            registered = title != null,
        )
    }

    private fun conflict(root: File, name: String, ignore: String?): Boolean {
        val target = File(root, name)
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) return true
        val children = root.listFiles() ?: return false
        return children.any { it.name != ignore && it.name.equals(name, ignoreCase = true) }
    }

    private fun isRealDirectory(file: File): Boolean =
        Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun normalizePath(path: String): String {
        val trimmed = path.trimEnd('/')
        return if (trimmed.isEmpty()) "/" else trimmed
    }
}
