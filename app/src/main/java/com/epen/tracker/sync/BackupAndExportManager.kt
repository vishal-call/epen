package com.epen.tracker.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.epen.tracker.capture.ParserRegistry
import com.epen.tracker.capture.RegistryConfig
import com.epen.tracker.data.db.DatabaseKeyManager
import com.epen.tracker.data.db.EpenDatabase
import com.epen.tracker.data.db.TransactionDao
import com.epen.tracker.data.db.TransactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupAndExportManager(
    private val context: Context,
    private val database: EpenDatabase,
    private val transactionDao: TransactionDao,
    private val parserRegistry: ParserRegistry
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun exportCsvToUri(): Uri = withContext(Dispatchers.IO) {
        val txs = transactionDao.getAllTransactions()
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val csvFile = File(exportDir, "epen_transactions_$stamp.csv")
        csvFile.writeText(formatCsv(txs))
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", csvFile)
    }

    suspend fun exportEncryptedDbToUri(recoveryPassword: String? = null): Uri = withContext(Dispatchers.IO) {
        runCatching {
            database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { }
        }
        val dbFile = context.getDatabasePath("epen_encrypted.db")
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val snapshot = File(exportDir, "epen_backup_$stamp.db.enc")
        val pw = recoveryPassword?.trim()
        if (!pw.isNullOrEmpty()) {
            val rawPassphrase = DatabaseKeyManager.getOrCreatePassphrase(context)
            val packed = packPortableBackup(dbFile.readBytes(), rawPassphrase, pw)
            snapshot.writeBytes(packed)
        } else {
            dbFile.copyTo(snapshot, overwrite = true)
        }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", snapshot)
    }

    suspend fun isPortableBackup(sourceUri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val header = ByteArray(PORTABLE_MAGIC.size)
            val readCount = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                input.read(header)
            } ?: 0
            readCount == PORTABLE_MAGIC.size && header.contentEquals(PORTABLE_MAGIC)
        }.getOrDefault(false)
    }

    suspend fun restoreEncryptedDbFromUri(sourceUri: Uri, recoveryPassword: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dbFile = context.getDatabasePath("epen_encrypted.db")
            val rawBytes = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                ?: error("Unable to open backup file")
            require(rawBytes.size > 1024) { "Backup file is too small or invalid" }

            val isPortable = rawBytes.size > PORTABLE_MAGIC.size &&
                rawBytes.copyOfRange(0, PORTABLE_MAGIC.size).contentEquals(PORTABLE_MAGIC)

            if (isPortable) {
                val pw = recoveryPassword?.trim()
                require(!pw.isNullOrEmpty()) { "Recovery password required for portable backup" }
                val (recoveredKey, dbBytes) = unpackPortableBackup(rawBytes, pw)
                database.close()
                File("${dbFile.path}-wal").delete()
                File("${dbFile.path}-shm").delete()
                dbFile.parentFile?.mkdirs()
                dbFile.writeBytes(dbBytes)
                DatabaseKeyManager.storePassphrase(context, recoveredKey)
            } else {
                database.close()
                File("${dbFile.path}-wal").delete()
                File("${dbFile.path}-shm").delete()
                dbFile.parentFile?.mkdirs()
                dbFile.writeBytes(rawBytes)
            }
            Unit
        }
    }

    fun launchShareIntent(uri: Uri, mimeType: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun updateRegexConfigFromUrl(urlString: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val parsed = json.decodeFromString<RegistryConfig>(body)
            val overrideFile = File(context.filesDir, "parser_registry_override.json")
            overrideFile.writeText(body)
            parserRegistry.reload()
            parsed.version
        }
    }

    companion object {
        private val PORTABLE_MAGIC = "EPENBAK1".toByteArray(Charsets.US_ASCII)
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val PBKDF2_ITERS = 65_536

        private fun deriveKeyFromPassword(password: String, salt: ByteArray): SecretKeySpec {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERS, 256)
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        }

        fun packPortableBackup(dbBytes: ByteArray, rawPassphrase: ByteArray, password: String): ByteArray {
            val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
            val key = deriveKeyFromPassword(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val wrappedKey = cipher.doFinal(rawPassphrase)
            val iv = cipher.iv
            val lenBuf = ByteBuffer.allocate(4).putInt(wrappedKey.size).array()

            return ByteArrayOutputStream().apply {
                write(PORTABLE_MAGIC)
                write(salt)
                write(iv)
                write(lenBuf)
                write(wrappedKey)
                write(dbBytes)
            }.toByteArray()
        }

        fun unpackPortableBackup(backupBytes: ByteArray, password: String): Pair<ByteArray, ByteArray> {
            val minHeader = PORTABLE_MAGIC.size + SALT_LEN + IV_LEN + 4
            require(backupBytes.size > minHeader) { "Corrupt portable backup header" }
            require(backupBytes.copyOfRange(0, PORTABLE_MAGIC.size).contentEquals(PORTABLE_MAGIC)) {
                "Not a portable Epen backup"
            }
            var pos = PORTABLE_MAGIC.size
            val salt = backupBytes.copyOfRange(pos, pos + SALT_LEN); pos += SALT_LEN
            val iv = backupBytes.copyOfRange(pos, pos + IV_LEN); pos += IV_LEN
            val wrappedLen = ByteBuffer.wrap(backupBytes, pos, 4).int; pos += 4
            require(wrappedLen in 16..256 && pos + wrappedLen < backupBytes.size) {
                "Invalid wrapped key metadata"
            }
            val wrappedKey = backupBytes.copyOfRange(pos, pos + wrappedLen); pos += wrappedLen
            val dbBytes = backupBytes.copyOfRange(pos, backupBytes.size)

            val key = deriveKeyFromPassword(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val rawPassphrase = try {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                cipher.doFinal(wrappedKey)
            } catch (_: Exception) {
                error("Incorrect recovery password")
            }
            return rawPassphrase to dbBytes
        }

        fun formatCsv(transactions: List<TransactionEntity>): String {
            val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val sb = StringBuilder()
            sb.appendLine("id,timestamp,type,amount_inr,net_amount_inr,payee,vpa,category,source_app,bank_account,instrument,upi_ref_id,status")
            for (tx in transactions) {
                val ts = dateFmt.format(Date(tx.timestampMillis))
                val amt = String.format(Locale.US, "%.2f", tx.amountPaise / 100.0)
                val net = String.format(Locale.US, "%.2f", tx.netAmountPaise / 100.0)
                sb.appendLine(
                    listOf(
                        tx.id.toString(),
                        csvEscape(ts),
                        tx.type.name,
                        amt,
                        net,
                        csvEscape(tx.rawPayee ?: ""),
                        csvEscape(tx.vpa ?: ""),
                        csvEscape(tx.categoryId ?: ""),
                        csvEscape(tx.sourceApp),
                        csvEscape(tx.bankAccountLast4 ?: ""),
                        tx.instrumentType.name,
                        csvEscape(tx.upiRefId ?: ""),
                        tx.status.name
                    ).joinToString(",")
                )
            }
            return sb.toString()
        }

        private fun csvEscape(value: String): String {
            val escaped = value.replace("\"", "\"\"")
            return "\"$escaped\""
        }
    }
}
