package app.lernet.config.subscription

import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.ServerCertificate
import app.lernet.config.model.ServerCertificate.Check

/** Positions in the parsed answer, never the source URL, credentials or provider-supplied names.
 * The two fingerprints may be compared explicitly. Neither is included in messages or receipts. */
class CertificateChange internal constructor(
    val cassette: Int,
    val exit: Int,
    val reason: Reason,
    val before: ServerCertificate?,
    val after: ServerCertificate?,
) {
    enum class Reason(val label: String) {
        UNVERIFIED("Отключится проверка сертификата"),
        NEW_UNVERIFIED("Новый выход без проверки сертификата"),
        REMOVED("Снимется привязка к сертификату"),
        REPLACED("Изменится отпечаток сертификата"),
        PIN_ONLY("Останется только проверка отпечатка"),
        TLS_DISABLED("Для выхода отключится TLS"),
        PUBLIC_KEYS("Проверка сервера перейдёт на отпечатки открытых ключей"),
        KEYS_CHANGED("Изменятся отпечатки открытых ключей"),
        KEYS_REMOVED("Снимется привязка к открытым ключам"),
    }

    companion object {
        internal fun compare(
            number: Int,
            existing: SubscribedConfig?,
            next: List<NormalizedOutbound>,
        ): List<CertificateChange> {
            val originals = existing?.outbounds.orEmpty().associateBy { it.id }
            return next.mapIndexedNotNull { index, row ->
                val old = originals[row.id]
                val prior = old?.let { ServerCertificate.protection(it.singBoxJson) }
                val nextProtection = ServerCertificate.protection(row.singBoxJson)
                val before = prior?.certificate
                val after = nextProtection.certificate
                val reason = if (prior?.active == true && !nextProtection.active) {
                    Reason.TLS_DISABLED
                } else {
                    reason(old == null, before, after) ?: return@mapIndexedNotNull null
                }
                CertificateChange(number, index + 1, reason, before, after)
            }
        }

        private fun reason(added: Boolean, before: ServerCertificate?, after: ServerCertificate?): Reason? = when {
            before == after -> null
            after?.check == Check.UNVERIFIED -> if (added) Reason.NEW_UNVERIFIED else Reason.UNVERIFIED
            before?.check == Check.PUBLIC_KEYS && after?.check == Check.PUBLIC_KEYS -> Reason.KEYS_CHANGED
            before?.check == Check.PUBLIC_KEYS -> Reason.KEYS_REMOVED
            before?.sha256 != null && after?.sha256 == null -> Reason.REMOVED
            before?.sha256 != null && before.sha256 != after?.sha256 -> Reason.REPLACED
            !added && after?.check == Check.PUBLIC_KEYS && before?.check != Check.UNVERIFIED -> Reason.PUBLIC_KEYS
            !added && after?.check == Check.PIN_ONLY && before?.check != Check.UNVERIFIED -> Reason.PIN_ONLY
            else -> null
        }

        fun summary(changes: List<CertificateChange>): String =
            changes.groupingBy { it.reason }.eachCount().entries.joinToString("\n") { (reason, count) ->
                "${reason.label} · $count"
            }
    }
}
