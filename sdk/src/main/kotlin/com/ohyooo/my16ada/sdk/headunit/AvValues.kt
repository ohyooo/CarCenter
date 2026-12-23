
package com.ohyooo.my16ada.sdk.headunit

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.ObjectStreamConstants.SC_SERIALIZABLE
import java.io.ObjectStreamConstants.STREAM_MAGIC
import java.io.ObjectStreamConstants.STREAM_VERSION
import java.io.ObjectStreamConstants.TC_ARRAY
import java.io.ObjectStreamConstants.TC_CLASSDESC
import java.io.ObjectStreamConstants.TC_ENDBLOCKDATA
import java.io.ObjectStreamConstants.TC_NULL
import java.io.ObjectStreamConstants.TC_OBJECT
import java.io.ObjectStreamConstants.TC_REFERENCE
import java.io.ObjectStreamConstants.TC_STRING
import java.io.ObjectStreamConstants.baseWireHandle


internal class AvValues(bytes: ByteArray) {
    private val input = DataInputStream(ByteArrayInputStream(bytes))
    private val references = ArrayList<Any>()
    private companion object {
        private const val STREAM_HEADER = ((STREAM_MAGIC.toInt() and 0xffff) shl 16) or STREAM_VERSION.toInt()
        const val BASE = "com.mitsubishielectric.ada.appservice.avapservice.data."


        fun ints(vararg names: String) = names.associateWith { 'I' }
        val layouts = mapOf(
            BASE+"AvPlayRadioParameter" to ints("mBandType", "mFrequency"),
            BASE+"SoundSetting" to ints("mBass","mMiddle","mTreble","mFader","mBalance","mWoofer","mMultiCh"),
            BASE+"VolumeRequest" to ints("mReqestor","mType","mVolume","mVolumeType"),
            BASE+"DabInfo" to (ints("mBandRange","mEnsembleId","mServiceId","mServiceComponentId",
                "mChId","mPtyGroupId","mSignalLevel") +
                listOf("mDabTaSetting","mDabTaInterruptIndicator","mDabDabLinkSetting","mDabDabLinkStatus",
                    "mDabFmLinkSetting","mDabFmLinkIndicator","mShortFormType","mUpdateEnsList","mUpdateSrvList")
                    .associateWith { 'Z' } +
                listOf("mEnsembleName","mServiceName","mShortFormServiceName","mShortFormEnsenmbleName")
                    .associateWith { 'L' } +
                mapOf("mShortFormService" to '[', "mShortFormEnsemble" to '[')),
            "java.lang.Boolean" to mapOf("value" to 'Z'),
            "java.lang.Integer" to ints("value")
        )
    }
    private fun tag()=input.readUnsignedByte()
    private fun ref()=references[input.readInt() - baseWireHandle]
    private fun text(): String? = when(tag()) {
        TC_NULL.toInt() -> null
        TC_REFERENCE.toInt() -> ref() as String
        TC_STRING.toInt() -> input.readUTF().also { require(it.length<=4096); references.add(it) }
        else -> throw IllegalArgumentException("Unexpected string")
    }

    private fun byteArray(): String? {
        val bytes = when(tag()) {
            TC_NULL.toInt() -> return null
            TC_REFERENCE.toInt() -> ref() as ByteArray
            TC_ARRAY.toInt() -> {
                when(tag()) {
                    TC_CLASSDESC.toInt() -> {
                        require(input.readUTF()=="[B")
                        input.readLong()
                        references.add("[B")
                        require(tag() == SC_SERIALIZABLE.toInt() && input.readUnsignedShort()==0 && tag()==TC_ENDBLOCKDATA.toInt() && tag()==TC_NULL.toInt())
                    }
                    TC_REFERENCE.toInt() -> require(ref()=="[B")
                    else -> throw IllegalArgumentException("Unknown array descriptor")
                }
                val n=input.readInt()
                require(n in 0..4096)
                ByteArray(n).also { input.readFully(it); references.add(it) }
            }
            else -> throw IllegalArgumentException("Unexpected byte array")
        }
        return bytes.joinToString(" ") { (it.toInt() and 255).toString(16).padStart(2,'0') }
    }

    fun decode(expected: String): Map<String,Any?> {
        val allowed = requireNotNull(layouts[expected])
        require(input.readInt() == STREAM_HEADER && tag()==TC_OBJECT.toInt() && tag()==TC_CLASSDESC.toInt())
        require(input.readUTF()==expected)
        val uid = input.readLong()
        if (expected == BASE+"DabInfo") require(uid == -5214478039589115770L)
        references.add(expected)
        require(tag() == SC_SERIALIZABLE.toInt())
        val n=input.readUnsignedShort()
        require(n==allowed.size)
        val fields=linkedMapOf<String,Char>()
        repeat(n) {
            val type=tag().toChar()
            val key=input.readUTF()
            require(allowed[key] == type && key !in fields)
            when(type) {
                'L' -> require(text()=="Ljava/lang/String;")
                '[' -> require(text()=="[B")
                'I','Z' -> Unit
                else -> throw IllegalArgumentException("Unexpected field")
            }
            fields[key]=type
        }
        require(tag()==TC_ENDBLOCKDATA.toInt())
        if (expected=="java.lang.Integer") {
            require(tag()==TC_CLASSDESC.toInt() && input.readUTF()=="java.lang.Number")
            input.readLong()
            require(tag() == SC_SERIALIZABLE.toInt() && input.readUnsignedShort()==0 && tag()==TC_ENDBLOCKDATA.toInt())
        }
        require(tag()==TC_NULL.toInt())
        references.add(Unit)
        val result=fields.mapValues { [_,type] ->
            when(type) {
                'I' -> input.readInt()
                'Z' -> tag().also { require(it==0 || it==1) }==1
                'L' -> text()
                '[' -> byteArray()
                else -> null
            }
        }
        require(input.available()==0)
        return result
    }
}
