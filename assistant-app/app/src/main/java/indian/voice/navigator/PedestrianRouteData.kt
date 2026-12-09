package indian.voice.navigator
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.*
data class RoutePoint(val latitude:Double,val longitude:Double)
data class RouteManeuver(val beginIndex:Int,val endIndex:Int,val instruction:String)
data class PedestrianRouteData(val points:List<RoutePoint>,val maneuvers:List<RouteManeuver>,val destinationLatitude:Double,val destinationLongitude:Double){
 fun toJson():String{val r=JSONObject();val p=JSONArray();points.forEach{p.put(JSONObject().put("lat",it.latitude).put("lon",it.longitude))};val m=JSONArray();maneuvers.forEach{m.put(JSONObject().put("begin",it.beginIndex).put("end",it.endIndex).put("instruction",it.instruction))};r.put("points",p);r.put("maneuvers",m);r.put("destinationLat",destinationLatitude);r.put("destinationLon",destinationLongitude);return r.toString()}
 companion object{
  fun fromJson(raw:String):PedestrianRouteData{val r=JSONObject(raw);val pa=r.getJSONArray("points");val ps=buildList{for(i in 0 until pa.length()){val p=pa.getJSONObject(i);add(RoutePoint(p.getDouble("lat"),p.getDouble("lon")))}};val ma=r.getJSONArray("maneuvers");val ms=buildList{for(i in 0 until ma.length()){val m=ma.getJSONObject(i);add(RouteManeuver(m.optInt("begin"),m.optInt("end"),m.optString("instruction")))}};require(ps.size>=2);return PedestrianRouteData(ps,ms,r.getDouble("destinationLat"),r.getDouble("destinationLon"))}
  fun fetch(olat:Double,olon:Double,dlat:Double,dlon:Double):PedestrianRouteData{
   val req=JSONObject().put("locations",JSONArray().put(JSONObject().put("lat",olat).put("lon",olon)).put(JSONObject().put("lat",dlat).put("lon",dlon))).put("costing","pedestrian").put("costing_options",JSONObject().put("pedestrian",JSONObject().put("type","blind").put("walking_speed",3.5).put("step_penalty",180))).put("units","kilometers").put("language","hi-IN").put("directions_type","instructions").put("shape_format","polyline6")
   val url="https://valhalla1.openstreetmap.de/route?json="+URLEncoder.encode(req.toString(),"UTF-8");val c=(URL(url).openConnection() as HttpURLConnection).apply{requestMethod="GET";connectTimeout=20000;readTimeout=25000;setRequestProperty("Accept","application/json");setRequestProperty("User-Agent","BlindAssistantAndroid/1.0")}
   try{val code=c.responseCode;if(code !in 200..299)throw IOException("Routing server HTTP "+code);val response=JSONObject(c.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText()});val trip=response.optJSONObject("trip")?:throw IOException("No route response");val leg=trip.optJSONArray("legs")?.optJSONObject(0)?:throw IOException("No pedestrian route found");val ps=decode(leg.optString("shape"));if(ps.size<2)throw IOException("Route geometry missing");val ma=leg.optJSONArray("maneuvers")?:JSONArray();val ms=buildList{for(i in 0 until ma.length()){val m=ma.optJSONObject(i)?:continue;val s=m.optString("instruction").trim();if(s.isNotBlank())add(RouteManeuver(m.optInt("begin_shape_index").coerceIn(0,ps.lastIndex),m.optInt("end_shape_index").coerceIn(0,ps.lastIndex),s))}};return PedestrianRouteData(ps,ms,dlat,dlon)}finally{c.disconnect()}
  }
  private fun decode(s:String):List<RoutePoint>{val out=ArrayList<RoutePoint>();var i=0;var lat=0L;var lon=0L;while(i<s.length){var shift=0;var v=0L;var ch:Int;do{if(i>=s.length)throw IOException("Bad polyline");ch=s[i++].code-63;v=v or ((ch and 31).toLong() shl shift);shift+=5}while(ch>=32);lat+=if((v and 1L)!=0L)(v shr 1).inv() else v shr 1;shift=0;v=0L;do{if(i>=s.length)throw IOException("Bad polyline");ch=s[i++].code-63;v=v or ((ch and 31).toLong() shl shift);shift+=5}while(ch>=32);lon+=if((v and 1L)!=0L)(v shr 1).inv() else v shr 1;out.add(RoutePoint(lat/1e6,lon/1e6))};return out}
  fun distance(a:RoutePoint,b:RoutePoint):Double{val r=6371000.0;val p1=Math.toRadians(a.latitude);val p2=Math.toRadians(b.latitude);val dp=Math.toRadians(b.latitude-a.latitude);val dl=Math.toRadians(b.longitude-a.longitude);val h=sin(dp/2).pow(2)+cos(p1)*cos(p2)*sin(dl/2).pow(2);return 2*r*asin(sqrt(h.coerceIn(0.0,1.0)))}
 }
}