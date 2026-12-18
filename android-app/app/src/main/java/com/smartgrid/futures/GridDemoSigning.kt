package com.smartgrid.futures

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal object GridDemoSigning {
    fun validate(key:String,secret:String) {
        require(key.isNotEmpty()&&secret.isNotEmpty()){"Nhập đủ API Key và Secret HMAC Demo"}
        require(key.all{it in '!'..'~'}&&secret.all{it in '!'..'~'}){"API hoặc Secret có khoảng trắng, ký tự ẩn hoặc ký tự không hợp lệ"}
        require(!key.contains("PRIVATE KEY")&&!secret.contains("PRIVATE KEY")){"Chỉ hỗ trợ API HMAC hệ thống tạo, không hỗ trợ khóa RSA/Ed25519"}
    }
    fun unsigned(base:String,path:String,params:List<Pair<String,String>>):HttpUrl =
        (base+path).toHttpUrl().newBuilder().apply{
            params.forEach{(name,value)->addQueryParameter(name,value)}
        }.build()
    fun sign(secret:ByteArray,encodedPayload:String):String {
        val mac=Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret,"HmacSHA256"))
        val hex="0123456789abcdef"
        return buildString{
            for(byte in mac.doFinal(encodedPayload.toByteArray(Charsets.UTF_8))){
                val n=byte.toInt() and 255
                append(hex[n shr 4]);append(hex[n and 15])
            }
        }
    }
}
