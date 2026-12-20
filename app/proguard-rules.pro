# KaChat ProGuard rules

# Keep data classes used with Gson serialization (Retrofit DTOs)
-keepclassmembers class com.kachat.app.services.** { *; }
-keepclassmembers class com.kachat.app.models.** { *; }

# Same as above, for the Gson-deserialized inline-message envelopes that live in util instead of
# models (VoiceMessageContent in VoiceMessage.kt/ImageMessage.kt, MessageReplyContent in
# MessageReply.kt) — this package had no keep rule at all, so R8 was free to rename their fields
# in release builds. Gson's reflection then couldn't match "mimeType"/"content"/etc. from incoming
# JSON to the renamed fields, leaving them null even though the JSON genuinely had that data —
# confirmed via device logcat: every incoming photo/voice message failed to parse with
# "NullPointerException: Parameter specified as non-null is null" on an obfuscated method name,
# rendering as a raw JSON/base64 text bubble instead of an image, in release builds only (debug
# has isMinifyEnabled = false so this never reproduced there).
-keepclassmembers class com.kachat.app.util.** { *; }

# Gson-persisted payloads outside services/models/util, so nothing above covers them: R8 is free
# to rename their fields, which makes the persisted JSON readable only by the exact build that
# wrote it. (The KAS price Portfolio and the Send screens share is no longer one of them: since
# release audit 2026-11-27 L1 both write and read it by name in StoredKasPrice, no reflection.
# Before that only the Send screens' copy of the class was kept here, so each side read the
# other's record as price 0.)

# Release audit 2026-11-27 L1: more Gson-saved classes outside services/models/util. The release
# mapping had renamed these fields (a, b, c...), so the saved JSON was readable only while R8 kept
# handing out the same short names. Portfolio's price-history files, and Cold Storage's
# address-list snapshot (read back filtered: a row without `address` is dropped).
-keepclassmembers class com.kachat.app.repository.PortfolioRepository$StoredPricePoint { *; }
-keepclassmembers class com.kachat.app.repository.PortfolioRepository$StoredPriceHistory { *; }
-keepclassmembers class com.kachat.app.viewmodels.ColdStorageViewModel$AddressRow { *; }

# And two more in repository (audit AND-001): the per-network connection settings the Testnet
# switch sets aside, and one wallet's Message Requests state. Release builds before this rule
# wrote both with renamed fields; the stores detect such a record by its keys and reset it once
# (PersistedJson) instead of misreading it - Stored's four lists share one type, so a shifted
# mapping could have read the blocked list as the accepted one. Every other Gson-persisted class
# lives in services/models/util (kept above) or is listed here; GsonKeepRulesTest fails when a
# class outside those packages is handed to Gson without a rule.
-keepclassmembers class com.kachat.app.repository.ConnectionProfile { *; }
-keepclassmembers class com.kachat.app.repository.ChatRequestStore$Stored { *; }

# Gson: retain generic signatures of TypeToken and its (usually anonymous, e.g.
# `object : TypeToken<List<Account>>() {}`) subclasses. Without this, R8 can merge/strip those
# synthetic subclasses and drop the generic signature Gson reads at runtime, throwing
# "TypeToken must be created with a type argument" the moment any Gson-backed store (accounts,
# pending KNS commits, etc.) is read — confirmed via device logcat: WalletManager.createWallet()
# -> setActiveAccount() -> getAccounts() crashes on this exact line the instant an account is
# first saved, then every subsequent launch crash-loops on the same read at Application.onCreate.
# Only ever showed up in release builds since debug has isMinifyEnabled = false and R8 never
# runs there. Rule per Gson's own recommendation for R8 3.0+.
-keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken
-keep,allowobfuscation,allowshrinking class * extends com.google.gson.reflect.TypeToken

# Retrofit
-keepattributes Signature
-keepattributes Exceptions
-keep class retrofit2.** { *; }
-keepclasseswithmembers class * {
    @retrofit2.http.* <methods>;
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# gRPC
-keep class io.grpc.** { *; }
-dontwarn io.grpc.**

# Protobuf-lite (protowire.* generated messages, e.g. Messages.KaspadRequest/Rpc.RpcBlock):
# GeneratedMessageLite finds its own fields by name via reflection at runtime (for
# serialization), matching them against the schema descriptor — confirmed via device logcat,
# every single node probe failed with "RuntimeException: Field id_ for zf.b not found" the
# instant R8 renamed those fields, meaning every gRPC call threw before any network I/O ever
# happened. This is what actually caused every "connection status stuck red" report — nothing
# to do with networks/WiFi/seed nodes, which were red herrings from raw TCP-level testing that
# never touched this reflection failure. Standard rule per protobuf-lite's own R8 guidance.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

# Hilt
-keep class dagger.hilt.** { *; }
-dontwarn dagger.hilt.**

# Room
-keep class androidx.room.** { *; }

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Strip verbose/debug logging from release builds entirely (R8 removes the calls and, with them,
# any string-building they'd have done). Info/warn/error lines are kept — they are the field
# diagnostics ("ApiLog" failures, sync errors) and were already written not to carry secrets.
# Debug builds are untouched (isMinifyEnabled = false there).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Quantum-safe chats (iOS 5.6, QUANTUM_SAFE_CHATS.md 13.2): BouncyCastle's X-Wing, ML-KEM and ML-DSA, called directly,
# kept whole so a shrink can never change the bytes every K client has to agree on.
-keep class org.bouncycastle.pqc.crypto.xwing.** { *; }
-keep class org.bouncycastle.pqc.crypto.mlkem.** { *; }
-keep class org.bouncycastle.pqc.crypto.mldsa.** { *; }
