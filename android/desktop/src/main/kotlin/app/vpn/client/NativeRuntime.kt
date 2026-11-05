package app.vpn.client

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView

object NativeRuntime {
    /** JDK 17 Windows selector pipes fail with some non-ASCII temporary socket paths. */
    fun configureIpc() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        // Configure the actual NIO socket directory even when java.io.tmpdir uses an ASCII alias.
        // Windows may resolve that alias back into a Cyrillic user-profile path.
        val base = System.getenv("PUBLIC")?.takeIf { it.all { c -> c.code < 128 } && it.length < 60 } ?: return
        var directory: Path? = null
        try {
            directory = Files.createTempDirectory(Path.of(base), "kvn-ipc-")
            val permissions = Files.getFileAttributeView(directory, AclFileAttributeView::class.java)
                ?: error("Windows ACL support is required")
            val ownerOnly = AclEntry.newBuilder().setType(AclEntryType.ALLOW)
                .setPrincipal(Files.getOwner(directory))
                .setPermissions(AclEntryPermission.values().toSet())
                .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT).build()
            permissions.acl = listOf(ownerOnly)
            System.setProperty("jdk.net.unixdomain.tmpdir", directory.toString())
            val cleanup = directory
            Runtime.getRuntime().addShutdownHook(Thread { runCatching { Files.deleteIfExists(cleanup) } })
        } catch (_: Exception) {
            directory?.let { runCatching { Files.deleteIfExists(it) } }
        }
    }
}
