package indian.voice.navigator
import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.location.*
import android.os.*
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*
class NavigationService:Service(),LocationListener,TextToSpeech.OnInitListener{
 private lateinit var lm:LocationManager;private lateinit var tts:TextToSpeech;private val worker=Executors.newSingleThreadExecutor()
 @Volatile private var route:PedestrianRouteData?=null
 private var maneuverIndex=0;private var progressIndex=0;private var announcedStage=0;private var firstFixHandled=false;private var offRoute=0;private var rerouting=false;@Volatile private var ready=false;private val pendingSpeech=ArrayDeque<String>()
 override fun onCreate(){super.onCreate();lm=getSystemService(LOCATION_SERVICE) as LocationManager;tts=TextToSpeech(this,this);tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());channel()}
 override fun onInit(status:Int){if(status!=TextToSpeech.SUCCESS){ready=false;return};var result=tts.setLanguage(Locale("hi","IN"));if(result==TextToSpeech.LANG_MISSING_DATA||result==TextToSpeech.LANG_NOT_SUPPORTED){result=tts.setLanguage(Locale.getDefault())};if(result==TextToSpeech.LANG_MISSING_DATA||result==TextToSpeech.LANG_NOT_SUPPORTED){result=tts.setLanguage(Locale.US)};ready=result!=TextToSpeech.LANG_MISSING_DATA&&result!=TextToSpeech.LANG_NOT_SUPPORTED;if(ready){tts.setSpeechRate(0.95f);synchronized(pendingSpeech){while(pendingSpeech.isNotEmpty()){speakNow(pendingSpeech.removeFirst())}}}}
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{if(intent?.action==ACTION_STOP){say("यात्रा रोक दी गई है।");stopNav();return START_NOT_STICKY};val raw=intent?.getStringExtra(EXTRA_ROUTE)?:return START_NOT_STICKY;try{route=PedestrianRouteData.fromJson(raw);startForeground(NOTIFICATION_ID,notification());say("पैदल नेविगेशन शुरू। सफेद छड़ी या गाइड डॉग का उपयोग जारी रखें। सड़क पार करने से पहले ट्रैफिक स्वयं जाँचें।");updates()}catch(e:Exception){say("नेविगेशन शुरू नहीं हो सका।");stopNav()};return START_STICKY}
 private fun updates(){if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){say("लोकेशन अनुमति उपलब्ध नहीं है।");stopNav();return};try{val p=if(lm.isProviderEnabled(LocationManager.GPS_PROVIDER))LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER;if(!lm.isProviderEnabled(p)){say("फोन की लोकेशन बंद है।");stopNav();return};lm.requestLocationUpdates(p,1500L,1f,this,Looper.getMainLooper())}catch(e:Exception){say("GPS शुरू नहीं हो सका।");stopNav()}}
 override fun onLocationChanged(loc:Location){
  val r=route?:return
  if(loc.accuracy>50f){if(!firstFixHandled)say("GPS की सटीकता कम है। खुले स्थान पर GPS का इंतज़ार करें।");return}
  val near=nearestForward(r.points,loc.latitude,loc.longitude)
  progressIndex=maxOf(progressIndex,near)
  val off=PedestrianRouteData.distance(RoutePoint(loc.latitude,loc.longitude),r.points[progressIndex])
  if(off>45)offRoute++ else offRoute=0
  if(offRoute>=4&&!rerouting){
   rerouting=true
   say("आप तय रास्ते से दूर हो सकते हैं। सुरक्षित जगह पर रुकें। नया रास्ता खोजा जा रहा है।")
   worker.execute{
    try{
     val fresh=PedestrianRouteData.fetch(loc.latitude,loc.longitude,r.destinationLatitude,r.destinationLongitude)
     route=fresh;progressIndex=0;maneuverIndex=0;announcedStage=0;firstFixHandled=false;offRoute=0
     say("नया रास्ता मिल गया है। सुरक्षित जगह पर रुककर निर्देश सुनें।")
    }catch(e:Exception){say("नया रास्ता नहीं मिल सका। सुरक्षित जगह पर रुकें और सहायता लें।")}
    finally{rerouting=false}
   }
   return
  }
  val dest=PedestrianRouteData.distance(RoutePoint(loc.latitude,loc.longitude),RoutePoint(r.destinationLatitude,r.destinationLongitude))
  if(dest<12){say("आप मंजिल के पास पहुँच गए हैं। आसपास की स्थिति स्वयं जाँचें।");stopNav();return}
  if(!firstFixHandled){
   firstFixHandled=true
   if(r.maneuvers.isNotEmpty()){say("रास्ता शुरू। "+r.maneuvers[0].instruction);maneuverIndex=1}
   else say("रास्ता शुरू। आसपास की स्थिति जाँचकर आगे बढ़ें।")
   return
  }
  if(maneuverIndex>=r.maneuvers.size)return
  val next=r.maneuvers[maneuverIndex]
  val target=next.beginIndex.coerceIn(0,r.points.lastIndex)
  val remaining=along(r.points,progressIndex,target)
  val stage=when{remaining<=5.0->3;remaining<=20.0->2;remaining<=50.0->1;else->0}
  if(stage>announcedStage){
   val steps=(remaining/0.7).roundToInt().coerceAtLeast(1)
   when(stage){
    1->say("लगभग "+steps+" कदम, यानी "+remaining.roundToInt()+" मीटर बाद, "+next.instruction)
    2->say("अब लगभग "+steps+" कदम बाकी हैं। "+next.instruction)
    3->{say("अब मुड़ने का निर्देश: "+next.instruction);maneuverIndex++;announcedStage=0}
   }
   if(stage<3)announcedStage=stage
  }
 }
 private fun nearestForward(ps:List<RoutePoint>,lat:Double,lon:Double):Int{
  val from=(progressIndex-3).coerceAtLeast(0);val to=(progressIndex+40).coerceAtMost(ps.lastIndex)
  var best=from;var d=Double.MAX_VALUE;val current=RoutePoint(lat,lon)
  for(i in from..to){val x=PedestrianRouteData.distance(current,ps[i]);if(x<d){d=x;best=i}}
  return best
 }
 private fun along(ps:List<RoutePoint>,a:Int,b:Int):Double{
  if(b<=a)return 0.0
  var d=0.0
  for(i in a until b.coerceAtMost(ps.lastIndex))d+=PedestrianRouteData.distance(ps[i],ps[i+1])
  return d
 }
 private fun say(message:String){
  if(activityVisible){
   sendBroadcast(Intent(ACTION_SPEAK).setPackage(packageName).putExtra(EXTRA_SPEECH,message))
   return
  }
  synchronized(pendingSpeech){
   if(ready){speakNow(message)}else{
    if(pendingSpeech.size>=20)pendingSpeech.removeFirst()
    pendingSpeech.addLast(message)
   }
  }
 }
 private fun speakNow(message:String){
  if(::tts.isInitialized&&ready){
   tts.speak(message,TextToSpeech.QUEUE_ADD,null,"blind-assistant-"+System.nanoTime())
  }
 }
 private fun channel(){if(Build.VERSION.SDK_INT>=26){val c=NotificationChannel(CHANNEL,"पैदल नेविगेशन",NotificationManager.IMPORTANCE_LOW);(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(c)}}
 private fun notification():Notification{val open=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE);val stop=PendingIntent.getService(this,2,Intent(this,NavigationService::class.java).setAction(ACTION_STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE);return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_directions).setContentTitle("Blind Assistant").setContentText("पैदल नेविगेशन चालू है").setContentIntent(open).setOngoing(true).addAction(android.R.drawable.ic_media_pause,"यात्रा रोकें",stop).build()}
 private fun stopNav(){try{lm.removeUpdates(this)}catch(e:Exception){};stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
 override fun onProviderEnabled(provider:String){};override fun onProviderDisabled(provider:String){}
 @Deprecated("Deprecated") override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
 override fun onDestroy(){try{lm.removeUpdates(this)}catch(e:Exception){};if(::tts.isInitialized){tts.stop();tts.shutdown()};worker.shutdownNow();super.onDestroy()}
 override fun onBind(intent:Intent?):IBinder?=null
 companion object{@Volatile var activityVisible=false;const val EXTRA_ROUTE="route_json";const val ACTION_STOP="indian.voice.navigator.STOP_NAVIGATION";const val ACTION_SPEAK="indian.voice.navigator.SPEAK";const val EXTRA_SPEECH="speech_text";private const val CHANNEL="blind_assistant_nav";private const val NOTIFICATION_ID=7801}
}