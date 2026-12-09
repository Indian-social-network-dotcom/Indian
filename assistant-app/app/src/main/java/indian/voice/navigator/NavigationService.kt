package indian.voice.navigator
import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.location.*
import android.os.*
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*
class NavigationService:Service(),LocationListener,TextToSpeech.OnInitListener{
 private lateinit var lm:LocationManager;private lateinit var tts:TextToSpeech;private val worker=Executors.newSingleThreadExecutor()
 @Volatile private var route:PedestrianRouteData?=null
 private var maneuverIndex=0;private var offRoute=0;private var rerouting=false;@Volatile private var ready=false;private val pendingSpeech=ArrayDeque<String>();private var countdown=-1;private var previous=Double.POSITIVE_INFINITY;private var spoken=-1
 override fun onCreate(){super.onCreate();lm=getSystemService(LOCATION_SERVICE) as LocationManager;tts=TextToSpeech(this,this);tts.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());channel()}
 override fun onInit(status:Int){if(status!=TextToSpeech.SUCCESS){ready=false;return};var result=tts.setLanguage(Locale("hi","IN"));if(result==TextToSpeech.LANG_MISSING_DATA||result==TextToSpeech.LANG_NOT_SUPPORTED){result=tts.setLanguage(Locale.getDefault())};if(result==TextToSpeech.LANG_MISSING_DATA||result==TextToSpeech.LANG_NOT_SUPPORTED){result=tts.setLanguage(Locale.US)};ready=result!=TextToSpeech.LANG_MISSING_DATA&&result!=TextToSpeech.LANG_NOT_SUPPORTED;if(ready){tts.setSpeechRate(0.95f);synchronized(pendingSpeech){while(pendingSpeech.isNotEmpty()){speakNow(pendingSpeech.removeFirst())}}}}
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{if(intent?.action==ACTION_STOP){say("यात्रा रोक दी गई है।");stopNav();return START_NOT_STICKY};val raw=intent?.getStringExtra(EXTRA_ROUTE)?:return START_NOT_STICKY;try{route=PedestrianRouteData.fromJson(raw);startForeground(NOTIFICATION_ID,notification());say("पैदल नेविगेशन शुरू। सफेद छड़ी या गाइड डॉग का उपयोग जारी रखें। सड़क पार करने से पहले ट्रैफिक स्वयं जाँचें।");updates()}catch(e:Exception){say("नेविगेशन शुरू नहीं हो सका।");stopNav()};return START_STICKY}
 private fun updates(){if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){say("लोकेशन अनुमति उपलब्ध नहीं है।");stopNav();return};try{val p=if(lm.isProviderEnabled(LocationManager.GPS_PROVIDER))LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER;if(!lm.isProviderEnabled(p)){say("फोन की लोकेशन बंद है।");stopNav();return};lm.requestLocationUpdates(p,1500L,1f,this,Looper.getMainLooper())}catch(e:Exception){say("GPS शुरू नहीं हो सका।");stopNav()}}
 override fun onLocationChanged(loc:Location){val r=route?:return;val near=nearest(r.points,loc.latitude,loc.longitude);val off=PedestrianRouteData.distance(RoutePoint(loc.latitude,loc.longitude),r.points[near]);if(off>45&&loc.accuracy<=40)offRoute++ else offRoute=0
  if(offRoute>=3&&!rerouting){rerouting=true;say("आप रास्ते से दूर हो सकते हैं। सुरक्षित जगह पर रुकें। नया रास्ता खोजा जा रहा है।");worker.execute{try{val fresh=PedestrianRouteData.fetch(loc.latitude,loc.longitude,r.destinationLatitude,r.destinationLongitude);route=fresh;maneuverIndex=0;countdown=-1;previous=Double.POSITIVE_INFINITY;spoken=-1;offRoute=0;say("नया पैदल रास्ता मिल गया है। सुरक्षित जगह से आगे बढ़ें।")}catch(e:Exception){say("नया रास्ता नहीं मिल सका। सुरक्षित जगह पर रुकें और सहायता लें।")}finally{rerouting=false}}}
  val dest=PedestrianRouteData.distance(RoutePoint(loc.latitude,loc.longitude),RoutePoint(r.destinationLatitude,r.destinationLongitude));if(dest<12){say("आप मंजिल के पास पहुँच गए हैं। आसपास की स्थिति स्वयं जाँचें।");stopNav();return}
  while(maneuverIndex<r.maneuvers.size&&r.maneuvers[maneuverIndex].beginIndex<=near){
   if(maneuverIndex>0&&spoken!=maneuverIndex){say(r.maneuvers[maneuverIndex].instruction);spoken=maneuverIndex}
   maneuverIndex++;countdown=-1;previous=Double.POSITIVE_INFINITY
  }
  if(maneuverIndex<r.maneuvers.size){
   val target=r.maneuvers[maneuverIndex].beginIndex
   val remaining=along(r.points,near,target)
   if(remaining<=50&&remaining>3){
    if(countdown<0)countdown=(floor(remaining/2)*2).toInt()
    while(countdown>=2&&remaining<=countdown-2)countdown-=2
    if(countdown>=2&&previous>countdown&&remaining<=countdown){
     say(countdown.toString()+" मीटर बाद "+r.maneuvers[maneuverIndex].instruction)
     countdown-=2
    }
   }
   previous=remaining
   if(remaining<=3&&spoken!=maneuverIndex){
    say(r.maneuvers[maneuverIndex].instruction);spoken=maneuverIndex
    maneuverIndex++;countdown=-1;previous=Double.POSITIVE_INFINITY
   }
  }
 }
 private fun nearest(ps:List<RoutePoint>,lat:Double,lon:Double):Int{var best=0;var d=Double.MAX_VALUE;for(i in ps.indices){val x=PedestrianRouteData.distance(RoutePoint(lat,lon),ps[i]);if(x<d){d=x;best=i}};return best}
 private fun along(ps:List<RoutePoint>,a:Int,b:Int):Double{if(b<=a)return 0.0;var d=0.0;for(i in a until b.coerceAtMost(ps.lastIndex))d+=PedestrianRouteData.distance(ps[i],ps[i+1]);return d}
 private fun say(s:String){synchronized(pendingSpeech){if(ready)speakNow(s)else{if(pendingSpeech.size>=20)pendingSpeech.removeFirst();pendingSpeech.addLast(s)}}}
 private fun speakNow(s:String){if(::tts.isInitialized&&ready)tts.speak(s,TextToSpeech.QUEUE_ADD,null,"blind-nav-"+System.nanoTime())}
 private fun channel(){if(Build.VERSION.SDK_INT>=26){val c=NotificationChannel(CHANNEL,"पैदल नेविगेशन",NotificationManager.IMPORTANCE_LOW);(getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(c)}}
 private fun notification():Notification{val open=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE);val stop=PendingIntent.getService(this,2,Intent(this,NavigationService::class.java).setAction(ACTION_STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE);return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_directions).setContentTitle("Blind Assistant").setContentText("पैदल नेविगेशन चालू है").setContentIntent(open).setOngoing(true).addAction(android.R.drawable.ic_media_pause,"यात्रा रोकें",stop).build()}
 private fun stopNav(){try{lm.removeUpdates(this)}catch(e:Exception){};stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
 override fun onProviderEnabled(provider:String){};override fun onProviderDisabled(provider:String){}
 @Deprecated("Deprecated") override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
 override fun onDestroy(){try{lm.removeUpdates(this)}catch(e:Exception){};if(::tts.isInitialized){tts.stop();tts.shutdown()};worker.shutdownNow();super.onDestroy()}
 override fun onBind(intent:Intent?):IBinder?=null
 companion object{const val EXTRA_ROUTE="route_json";const val ACTION_STOP="indian.voice.navigator.STOP_NAVIGATION";private const val CHANNEL="blind_assistant_nav";private const val NOTIFICATION_ID=7801}
}