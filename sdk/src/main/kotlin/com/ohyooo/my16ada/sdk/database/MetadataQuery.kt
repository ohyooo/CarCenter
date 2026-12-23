
package com.ohyooo.my16ada.sdk.database

import com.ohyooo.my16ada.sdk.BinderQuery

import android.os.Parcel
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading


internal enum class MetadataQuery(val endpoint: String, override val tx: Int, val method: String, val label: String) : BinderQuery {
    PHONE("AcuraLink",47,"getPhoneNumber","AcuraLink 电话"),
    QQCALL("Emergency",35,"getQQCallSettingConnect","QQCall 电话"),
    DESTINATION("Emergency",63,"getDefaultDestination","默认紧急通信目标"),
    DESTINATIONS("Emergency",64,"getDestinationList","紧急通信目标列表"),
    ROADSIDE("Telematics",1,"getProvisioningData","救援配置"),
    CACHED("Telematics",6,"getDialupInfo","拨号缓存"),
    LIST("Telematics",13,"getDialupInfoAll","拨号配置列表"),
    CURRENT("Telematics",14,"getCurrentDialupInfo","当前拨号配置"),
    ONE("Telematics",12,"getDialupInfoOne","拨号配置单项");

    val pkg = "com.mitsubishielectric.ada.appservice." + endpoint.lowercase(java.util.Locale.US)
    val component = pkg+"."+endpoint+"ApService"
    val descriptor = pkg+".I"+endpoint+"ApService"
    val id = "database.metadata.$endpoint.$tx"
    val group = "通信配置"
    fun arguments(sizes: Map<Int,Int>): List<IntArray> = when (this) {
        LIST -> (0..2).map { intArrayOf(it) }
        CURRENT -> (0..1).map { intArrayOf(it) }
        ONE -> (0..2).flatMap { kind ->
            (0 until (sizes[kind] ?: 0).coerceIn(0,50)).map { intArrayOf(kind,it) }
        }
        else -> listOf(intArrayOf())
    }
}


internal class MetadataWire(private val data: Parcel, private val q: MetadataQuery, private val args: IntArray) {
    private val result = arrayListOf<Reading>()
    private val key = q.id + args.joinToString("") { ".$it" }
    private val label = q.label + args.joinToString("") { " [$it]" }
    private val now = System.currentTimeMillis()
    private fun add(name: String, title: String, value: Any?, type: String, at: Int? = null) {
        val slot = if (at == null) "" else ".$at"
        val suffix = if (at == null) "" else " [$at]"
        result += Reading("$key$slot.$name", "$label$suffix · $title",q.group,value?.toString(),
            state=if (value == null) DataState.UNAVAILABLE else DataState.CACHED,
            source=q.descriptor+" #"+q.tx,observedAtMillis=now,
            detail="原服务返回，号码与个人字段只显示非空状态，账号和密码字段已跳过。空列表也可能是服务回退",
            valueType=type)
    }
    private fun int(): Int { require(data.dataAvail() >= 4); return data.readInt() }
    private fun flag(): Boolean = when (int()) {
        0 -> false
        1 -> true
        else -> error("Invalid flag")
    }
    @IgnorableReturnValue
    private fun span(): Int {
        val n = int()
        require(n in -1..262144)
        if (n >= 0) {
            val bytes = ((n+1)*2+3) and -4
            require(data.dataAvail() >= bytes)
            data.setDataPosition(data.dataPosition()+bytes)
        }
        return n
    }
    private fun present(name: String, title: String, at: Int? = null) {
        val n = span()
        add(name,title+"是否非空",if (n < 0) null else n != 0,"Boolean",at)
    }
    private fun code(name: String, title: String, at: Int?) {
        val start = data.dataPosition()
        val length = span()
        if (length !in 0..64) {
            add(name,title,if (length < 0) null else "已遮罩","String",at)
            return
        }
        val end = data.dataPosition()
        data.setDataPosition(start)
        val value = requireNotNull(data.readString())
        require(value.length == length && data.dataPosition() == end)
        val safe = value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in " ._-" }
        add(name,title,if (safe) value else "已遮罩","String",at)
    }
    private fun item(at: Int?) {
        if (!flag()) { add("record","记录",null,"Parcelable",at); return }
        when (q) {
            MetadataQuery.DESTINATION, MetadataQuery.DESTINATIONS -> {
                present("isp","ISP 标识",at)
                present("title","目标名称",at)
                present("phone","电话号码",at)
                span(); span()
                add("means","通信方式",int(),"Int",at)
                add("dns","DNS 设置",int(),"Int",at)
                present("dns1","主 DNS",at)
                present("dns2","备用 DNS",at)
                require(int() == 2)
                add("userFree","用户自定义",flag(),"Boolean",at)
                add("target","设置目标",flag(),"Boolean",at)
            }
            MetadataQuery.ROADSIDE -> {
                val captions = listOf("经销商名称","经销商地址","经销商联系方式","经销商负责人","经销商负责人联系方式",
                    "保险联系方式","保险备注","保险负责人","保险负责人联系方式","道路服务联系方式","道路服务备注","道路救援联系方式")
                captions.forEachIndexed { n, title -> present("field$n",title) }
                code("status","道路救援状态",null)
            }
            MetadataQuery.CACHED, MetadataQuery.LIST, MetadataQuery.CURRENT, MetadataQuery.ONE -> {
                present("isp","ISP 标识",at)
                present("title1","名称一",at)
                present("title2","名称二",at)
                present("phone","电话号码",at)
                span(); span()
                present("cid","CID",at)
                code("protocol","协议",at)
                present("apn","APN",at)
                code("dns","DNS 设置",at)
                present("dns1","主 DNS",at)
                present("dns2","备用 DNS",at)
                present("proxy","代理配置",at)
                present("proxy1","代理设置项",at)
                code("mode","模式",at)
                code("modem","调制解调器",at)
                present("note","备注",at)
                span()
            }
            else -> error("Expected parcelable")
        }
    }
    fun decode(sizes: MutableMap<Int,Int>): List<Reading> {
        var size = -1
        when (q) {
            MetadataQuery.PHONE, MetadataQuery.QQCALL -> present("phone","号码")
            MetadataQuery.DESTINATIONS, MetadataQuery.CACHED, MetadataQuery.LIST -> {
                size = int()
                require(size in -1..256)
                add("count","记录数",size.takeIf { it >= 0 && (q != MetadataQuery.LIST || it > 0) },"Int")
                repeat(maxOf(0,size)) { item(it) }
            }
            else -> item(null)
        }
        require(data.dataAvail() == 0)
        if (q == MetadataQuery.LIST && size >= 0) sizes[args.single()] = size
        return result
    }
}
