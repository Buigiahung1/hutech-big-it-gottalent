package com.uth.smsguard

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal class Accounts(
    private val read: (String) -> String?,
    private val write: (Map<String,String?>) -> Boolean
) {
    companion object {
        private const val SESSION = "session"
        private val lock = Any()
        private val random = SecureRandom()
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val aliasPattern = Regex("[a-zA-Z0-9_]{3,32}")
        private val encoder = Base64.getEncoder()

        fun local(context: Context): Accounts {
            val prefs = context.getSharedPreferences("accounts_v1", Context.MODE_PRIVATE)
            return Accounts({ prefs.getString(it,null) }) { changes ->
                val edit = prefs.edit()
                changes.forEach { (key,value) -> edit.putString(key,value) }
                edit.commit()
            }
        }
    }

    private fun currentKey():String? {
        val key=read(SESSION) ?: return null
        if(!key.startsWith("id:") || key.length!=47)return null
        val record=read(key) ?: return null
        return key.takeIf { record.length==64 && runCatching {
            Base64.getDecoder().decode(record).size==48
        }.getOrDefault(false) }
    }
    fun active() = currentKey()!=null
    fun logout() = synchronized(lock) { write(mapOf(SESSION to null)) }
    fun deleteCurrent() = synchronized(lock) {
        val key=currentKey() ?: return false
        commit(mapOf(SESSION to null,key to null, recoveryKey(key) to null))
    }

    private fun id(alias:String):String? {
        if (!aliasPattern.matches(alias)) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(alias.lowercase().toByteArray())
        return "id:" + encoder.encodeToString(digest)
    }

    private fun valid(password:String) = password.length in 8..128 && password.isNotBlank()

    private fun passwordRecord(password:String, salt:ByteArray=ByteArray(16).also(random::nextBytes)):ByteArray {
        val chars=password.toCharArray()
        val spec=try { PBEKeySpec(chars,salt,600_000,256) } finally { chars.fill('\u0000') }
        val hash = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return salt + hash
    }

    private fun matches(key:String,password:String):Boolean {
        if(!valid(password))return false
        val encoded=read(key) ?: return false
        val stored=runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return false
        return stored.size==48 &&
            MessageDigest.isEqual(stored,passwordRecord(password,stored.copyOfRange(0,16)))
    }

    private fun commit(changes:Map<String,String?>):Boolean {
        // A failed SharedPreferences commit can still update its memory cache.
        val previous=changes.keys.associateWith(read)
        if(write(changes))return true
        write(previous)
        return false
    }

    fun submit(alias: String, password: String, register: Boolean):Boolean = synchronized(lock) {
        val key=id(alias) ?: return false
        if(register) {
            // Compatibility API for callers that cannot present a recovery code.
            if(!valid(password) || read(key)!=null)return false
            return commit(mapOf(key to encoder.encodeToString(passwordRecord(password)), SESSION to key))
        }
        matches(key,password) && commit(mapOf(SESSION to key))
    }

    private fun recoveryKey(key:String)="recovery_v1:$key"
    private fun verifier(key:String,code:String):ByteArray =
        MessageDigest.getInstance("SHA-256").digest((recoveryKey(key)+":"+code).toByteArray())

    // 120 bits of random entropy, one use. Only a verifier bound to this alias is persisted.
    private fun issue(key:String,changes:Map<String,String?>):String? {
        val code=buildString { repeat(24){append(ALPHABET[random.nextInt(ALPHABET.length)])} }
        val record=encoder.encodeToString(verifier(key,code))
        return if(commit(changes+(recoveryKey(key) to record)))code.chunked(4).joinToString("-") else null
    }

    fun register(alias:String,password:String):String? = synchronized(lock) {
        val key=id(alias) ?: return null
        if(active() || read(key)!=null || !valid(password))return null
        issue(key,mapOf(key to encoder.encodeToString(passwordRecord(password)), SESSION to key))
    }

    fun issueRecovery(currentPassword:String):String? = synchronized(lock) {
        val key=currentKey() ?: return null
        if(!matches(key,currentPassword))return null
        issue(key,emptyMap())
    }

    fun recover(alias:String,code:String,newPassword:String):String? = synchronized(lock) {
        if(active() || !valid(newPassword) || code.length !in 24..64)return null
        val key=id(alias) ?: return null
        val canonical=code.filterNot { it=='-' || it.isWhitespace() }.uppercase()
        if(canonical.length!=24 || canonical.any { it !in ALPHABET })return null
        val encoded=read(recoveryKey(key)) ?: return null
        val expected=runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        if(read(key)==null || !MessageDigest.isEqual(expected,verifier(key,canonical)))return null
        issue(key,mapOf(key to encoder.encodeToString(passwordRecord(newPassword)), SESSION to key))
    }
}
