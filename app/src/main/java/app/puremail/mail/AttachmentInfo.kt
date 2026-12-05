package app.puremail.mail

import org.json.JSONArray
import org.json.JSONObject

data class AttachmentInfo(val name: String, val size: Long, val path: String, val mime: String)

object AttachmentJson {
    fun encode(list: List<AttachmentInfo>): String {
        val arr = JSONArray()
        for (a in list) {
            val o = JSONObject()
            o.put("n", a.name)
            o.put("s", a.size)
            o.put("p", a.path)
            o.put("m", a.mime)
            arr.put(o)
        }
        return arr.toString()
    }

    fun decode(json: String?): List<AttachmentInfo> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val out = ArrayList<AttachmentInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(AttachmentInfo(o.getString("n"), o.getLong("s"), o.getString("p"), o.getString("m")))
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }
}
