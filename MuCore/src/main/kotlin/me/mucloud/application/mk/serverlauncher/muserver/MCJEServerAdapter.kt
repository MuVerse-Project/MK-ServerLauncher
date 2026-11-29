package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import java.lang.reflect.Type

object MCJEServerAdapter: JsonSerializer<MCJEServer> {
    override fun serialize(s: MCJEServer, t: Type, c: JsonSerializationContext): JsonElement =
        JsonObject().apply{
            val targetMSI = s.msi
            val targetMSS = s.mss
            addProperty("msid", targetMSI.msid)
            addProperty("name", targetMSI.name)
            addProperty("desc", targetMSI.desc)
            addProperty("version", targetMSI.version)
            addProperty("type", targetMSI.type.id)
            addProperty("env", targetMSI.env.name)
            addProperty("port", s.mssc.port)
            addProperty("status", targetMSS.code)
        }
}