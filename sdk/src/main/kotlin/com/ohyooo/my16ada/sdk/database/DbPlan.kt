
package com.ohyooo.my16ada.sdk.database

import com.ohyooo.my16ada.sdk.BinderQuery



internal fun avDatabaseFieldEnabled(code: Int): Boolean = code != 7 && code != 26 && code != 49

internal data class DbField(val code: Int, val label: String, val name: String, val privateId: Boolean, val location: Boolean)
internal class DbPlan(val key: String, val group: String, fields: List<DbField>, val queries: List<DbQuery>) {
    val descriptor = DB_PREFIX + key
    val fields = fields.filter { key != "Av" || avDatabaseFieldEnabled(it.code) }.associateBy { it.code }
}


internal class DbSources {
    val diag = linkedSetOf<Int>()
    val app = linkedSetOf<Int>()
    val bluetooth = linkedMapOf<Int,String>()
    val serials = linkedMapOf<Int,String>()
}

internal class DbQuery(override val tx: Int, val name: String, val type: String, val shape: String, val selector: String, val location: Boolean) : BinderQuery {

    val fields by lazy { dbLayout(type) }
    fun prefix(plan: DbPlan) = "database."+plan.key+"."+tx


    fun instances(plan: DbPlan, seen: DbSources, guide: IntArray, tracks: IntArray, fuelLimit: Int, geo: Boolean): List<IntArray> =
        if (location && !geo) emptyList() else when (selector) {
            "FIELDS" -> plan.fields.values.filter { geo || !it.location }.map { it.code }.chunked(24).map { it.toIntArray() }
            "GUIDE" -> guide.map { intArrayOf(it) }
            "TRACK" -> tracks.map { intArrayOf(it) }
            "PHONE_DIAG" -> seen.diag.map { intArrayOf(it) }
            "PHONE_APP" -> seen.app.map { intArrayOf(it) }
            "SHORTCUT" -> listOf(intArrayOf(0, 25))
            "ML" -> (0..2).map { intArrayOf(it) }
            "LOG" -> listOf(intArrayOf(fuelLimit))
            "NONE", "COUNT" -> listOf(intArrayOf())
            else -> error("Unknown fixed database query")
        }
}


internal enum class AssistQuery(
    val endpoint: String, override val tx: Int, val method: String, val label: String, val dbSource: String
) : BinderQuery {
    BLUETOOTH("Emergency",1,"getE911SettingHondaLinkAssist","蓝牙 HondaLink Assist","database.Emergency.2.17"),
    CARPLAY_ASSIST("Emergency",67,"getHondaLinkAssistSettingForCarPlay","CarPlay HondaLink Assist","database.PhoneCoordination.21"),
    CARPLAY_REGISTERED("CarPlay",7,"getE911RegistrationInfo","CarPlay E911 登记","database.PhoneCoordination.21");

    val pkg = "com.mitsubishielectric.ada.appservice." + if (endpoint == "Emergency") "emergency" else "carplayapservice"
    val component = pkg+"."+endpoint+"ApService"
    val descriptor = pkg+".I"+endpoint+"ApService"
    val id = "database.assist.$endpoint.$tx"
}
