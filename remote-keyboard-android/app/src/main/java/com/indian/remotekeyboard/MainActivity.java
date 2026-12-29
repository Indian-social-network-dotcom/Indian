package com.indian.remotekeyboard;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class MainActivity extends Activity {
    private static final int PORT=45871, AUDIO_PORT=45872, ROUNDS=200000;
    private final ExecutorService io=Executors.newCachedThreadPool();
    private final ScheduledExecutorService heartbeat=Executors.newSingleThreadScheduledExecutor();
    private Socket socket; private BufferedWriter writer; private volatile boolean connected=false;
    private volatile boolean autoReconnect=false,reconnecting=false; private volatile String lastIp=null; private String savedPassword=""; private volatile long lastPong=0; private ScheduledFuture<?> heartbeatTask=null;
    private AudioTrack audioTrack; private volatile boolean gestures=false;
    private LinearLayout root; private TextView status; private SharedPreferences prefs;
    private final Map<String,String> custom=new HashMap<>();
    private final List<String> chosenKeys=new ArrayList<>();
    private String assigningGesture=null; private boolean gestureTestMode=false; private String expectedGesture=null; private boolean customSetupOrigin=false; private Runnable backAction=null;
    private static final String[] KEY_NAMES={"A","B","C","D","E","F","G","H","I","J","K","L","M","N","O","P","Q","R","S","T","U","V","W","X","Y","Z","0","1","2","3","4","5","6","7","8","9","TAB","ENTER","ESC","SPACE","BACKSPACE","DELETE","INSERT","SHIFT","CTRL","ALT","WIN","UP","DOWN","LEFT","RIGHT","HOME","END","PAGEUP","PAGEDOWN","F1","F2","F3","F4","F5","F6","F7","F8","F9","F10","F11","F12","CAPSLOCK","NUMLOCK","VOLUME_UP","VOLUME_DOWN","VOLUME_MUTE","PRINTSCREEN","SCROLLLOCK","NUMPAD0","NUMPAD1","NUMPAD2","NUMPAD3","NUMPAD4","NUMPAD5","NUMPAD6","NUMPAD7","NUMPAD8","NUMPAD9","MULTIPLY","ADD","SUBTRACT","DECIMAL","DIVIDE","SEMICOLON","EQUAL","COMMA","MINUS","PERIOD","SLASH","BACKTICK","LBRACKET","BACKSLASH","RBRACKET","QUOTE","MENU","LWIN","RWIN","LSHIFT","RSHIFT","LCTRL","RCTRL","LALT","RALT","MEDIA_NEXT","MEDIA_PREVIOUS","MEDIA_STOP","MEDIA_PLAY_PAUSE","BROWSER_BACK","BROWSER_FORWARD","BROWSER_REFRESH","BROWSER_HOME"};
    private static final String[] GESTURES={"Swipe Left","Swipe Right","Swipe Up","Swipe Down","Double tap","Swipe Up + Left","Swipe Up + Right","Swipe Down + Left","Swipe Down + Right","Swipe Left + Up","Swipe Left + Down","Swipe Right + Up","Swipe Right + Down","Swipe Up + Down","Swipe Down + Up","Swipe Left + Right","Swipe Right + Left","Two-finger tap","Two-finger double tap","Two-finger swipe up","Two-finger swipe down","Two-finger swipe left","Two-finger swipe right","Three-finger tap","Three-finger double tap","Three-finger triple tap","Three-finger double tap and hold","Three-finger swipe up","Three-finger swipe down","Three-finger swipe left","Three-finger swipe right","Four-finger tap","Four-finger double tap","Four-finger swipe up","Four-finger swipe down","Four-finger swipe left","Four-finger swipe right","Long press","Double tap and hold","Two-finger double tap and hold","Four-finger double tap and hold"};
    @Override public void onCreate(Bundle b){super.onCreate(b);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);prefs=getSharedPreferences("remote_keyboard",0);loadCustom();showLogin();}
    private TextView label(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(Color.BLACK);t.setPadding(12,12,12,12);t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);return t;}
    private Button btn(String s,Runnable r){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());return b;}
    private void base(String title){root=new LinearLayout(this);root.setOrientation(1);root.setPadding(18,18,18,18);root.setBackgroundColor(Color.WHITE);root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);sc.addView(root);setContentView(sc);TextView heading=label(title,24);heading.setFocusable(true);heading.setAccessibilityHeading(true);if(android.os.Build.VERSION.SDK_INT>=28)heading.setAccessibilityPaneTitle(title);root.addView(heading);heading.post(()->{heading.requestFocus();heading.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);heading.announceForAccessibility(title);});}
    private void showLogin(){backAction=null;base("Remote Keyboard");EditText pass=new EditText(this);pass.setHint("Password");pass.setSingleLine(true);pass.setInputType(129);root.addView(pass);status=label("Laptop EXE ko open rakho. Phone aur laptop same Wi-Fi/hotspot par hon.",15);root.addView(status);root.addView(btn("Start Remote Keyboard",()->{String p=pass.getText().toString();if(!p.equals("roz")){status.setText("Password incorrect");return;}savedPassword=p;autoReconnect=true;lastIp=null;status.setText("Laptop ko dhoondh raha hoon...");io.execute(()->connectAndScan(p));}));}
    private void connectAndScan(String password){
        String ip=lastIp;
        if(ip==null||!isLaptopReachable(ip,500)){ip=findLaptop();}
        if(ip==null){runOnUiThread(()->status.setText("Laptop nahi mila. Same hotspot check karo aur dobara try karo."));scheduleReconnect();return;}
        final String connectedIp=ip;
        try{
            Socket s=new Socket();s.connect(new InetSocketAddress(connectedIp,PORT),1800);s.setTcpNoDelay(true);s.setKeepAlive(true);s.setSoTimeout(10000);
            BufferedReader in=new BufferedReader(new InputStreamReader(s.getInputStream(),"UTF-8"));BufferedWriter out=new BufferedWriter(new OutputStreamWriter(s.getOutputStream(),"UTF-8"));
            JSONObject challenge=new JSONObject(in.readLine());byte[] salt=Base64.getDecoder().decode(challenge.getString("salt"));byte[] nonce=Base64.getDecoder().decode(challenge.getString("nonce"));
            SecretKeyFactory f=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");PBEKeySpec spec=new PBEKeySpec(password.toCharArray(),salt,ROUNDS,256);byte[] key=f.generateSecret(spec).getEncoded();
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));String proof=hex(mac.doFinal(nonce));
            JSONObject auth=new JSONObject();auth.put("type","auth");auth.put("proof",proof);out.write(auth.toString()+"\n");out.flush();
            JSONObject response=new JSONObject(in.readLine());if(!response.optString("type").equals("authenticated"))throw new Exception("Authentication failed");
            s.setSoTimeout(0);final Socket connectionSocket=s;synchronized(this){socket=connectionSocket;writer=out;connected=true;lastIp=connectedIp;lastPong=System.currentTimeMillis();}
            runOnUiThread(()->{if(status!=null)showController(connectedIp);});
            startHeartbeat();io.execute(()->readControl(in,connectionSocket));io.execute(()->receiveAudio(connectedIp,connectionSocket));
        }catch(Exception e){connected=false;runOnUiThread(()->{if(status!=null)status.setText("Connection error: "+e.getMessage());});scheduleReconnect();}
    }
    private boolean isLaptopReachable(String ip,int timeout){try(Socket test=new Socket()){test.connect(new InetSocketAddress(ip,PORT),timeout);return true;}catch(Exception e){return false;}}
    private synchronized void startHeartbeat(){if(heartbeatTask!=null)heartbeatTask.cancel(false);heartbeatTask=heartbeat.scheduleWithFixedDelay(()->{if(connected){try{JSONObject p=new JSONObject();p.put("type","ping");send(p);if(System.currentTimeMillis()-lastPong>30000){try{if(socket!=null)socket.close();}catch(Exception ignored){}}}catch(Exception ignored){}}},8,8,TimeUnit.SECONDS);}
    private void scheduleReconnect(){if(!autoReconnect||reconnecting)return;reconnecting=true;io.execute(()->{try{while(autoReconnect&&!connected){try{Thread.sleep(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}if(!autoReconnect||connected)break;connectAndScan(savedPassword);}}finally{reconnecting=false;}});}
    private String hex(byte[] b){StringBuilder x=new StringBuilder();for(byte v:b)x.append(String.format(Locale.US,"%02x",v&255));return x.toString();}
    private String findLaptop(){
        Set<String> prefixes=new LinkedHashSet<>();
        try{
            Enumeration<NetworkInterface> interfaces=NetworkInterface.getNetworkInterfaces();
            while(interfaces!=null&&interfaces.hasMoreElements()){
                NetworkInterface ni=interfaces.nextElement();
                String name=ni.getName()==null?"":ni.getName().toLowerCase(Locale.US);
                if(!(name.startsWith("wlan")||name.startsWith("ap")||name.startsWith("swlan")||name.contains("wifi")))continue;
                try{if(!ni.isUp()||ni.isLoopback())continue;}catch(Exception ignored){continue;}
                Enumeration<InetAddress> addresses=ni.getInetAddresses();
                while(addresses.hasMoreElements()){
                    InetAddress address=addresses.nextElement();
                    if(!(address instanceof Inet4Address)||address.isLoopbackAddress()||address.isLinkLocalAddress()||!address.isSiteLocalAddress())continue;
                    byte[] raw=address.getAddress();
                    int a=raw[0]&255,b=raw[1]&255,c=raw[2]&255,d=raw[3]&255;
                    if(a==0||a==127||a>=224)continue;
                    int prefix=24;
                    for(InterfaceAddress ia:ni.getInterfaceAddresses()){
                        if(address.equals(ia.getAddress())){short p=ia.getNetworkPrefixLength();if(p>=23&&p<=30)prefix=p;break;}
                    }
                    int ip=(a<<24)|(b<<16)|(c<<8)|d;
                    int mask=prefix==24?0xFFFFFF00:(int)(0xFFFFFFFFL<<(32-prefix));
                    int network=ip&mask;
                    int count=1<<(32-prefix);
                    if(count>512){mask=0xFFFFFF00;network=ip&mask;count=256;}
                    prefixes.add(String.format(Locale.US,"%d.%d.%d.",(network>>>24)&255,(network>>>16)&255,(network>>>8)&255));
                }
            }
        }catch(Exception ignored){}
        // Also retain the normal Wi-Fi client-mode address as a fallback.
        try{
            WifiManager wm=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
            if(wm!=null){
                int dhcp=wm.getDhcpInfo().ipAddress;
                if(dhcp!=0){
                    String local=String.format(Locale.US,"%d.%d.%d.%d",dhcp&255,(dhcp>>8)&255,(dhcp>>16)&255,(dhcp>>24)&255);
                    String[] a=local.split("\\.");
                    if(a.length==4)prefixes.add(a[0]+"."+a[1]+"."+a[2]+".");
                }
            }
        }catch(Exception ignored){}
        if(prefixes.isEmpty())return null;
        ExecutorService scan=Executors.newFixedThreadPool(48);
        CompletionService<String> completed=new ExecutorCompletionService<>(scan);
        int submitted=0;
        try{
            for(String prefix:prefixes){
                for(int i=1;i<255;i++){
                    final String host=prefix+i;
                    completed.submit(()->{
                        try(Socket candidate=new Socket()){
                            candidate.connect(new InetSocketAddress(host,PORT),350);
                            return host;
                        }catch(Exception ignored){return null;}
                    });
                    submitted++;
                }
            }
            long deadline=System.currentTimeMillis()+10000;
            for(int i=0;i<submitted;i++){
                long left=deadline-System.currentTimeMillis();
                if(left<=0)break;
                Future<String> result=completed.poll(left,TimeUnit.MILLISECONDS);
                if(result==null)break;
                try{String host=result.get();if(host!=null)return host;}catch(Exception ignored){}
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        finally{scan.shutdownNow();}
        return null;
    }
    private synchronized void send(JSONObject p){Socket owner=socket;BufferedWriter target=writer;if(target==null||!connected||owner==null||owner.isClosed()){runOnUiThread(()->{if(status!=null)status.setText("Command not sent: laptop connection is not ready.");});return;}try{target.write(p.toString());target.write("\n");target.flush();String sent="Sent to laptop: "+p.optString("type");runOnUiThread(()->{if(status!=null)status.setText(sent);});}catch(IOException e){final String reason=e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());runOnUiThread(()->{if(status!=null)status.setText("Command send failed: "+reason);Toast.makeText(MainActivity.this,"Command send failed: "+reason,Toast.LENGTH_LONG).show();});if(socket==owner){connected=false;try{owner.close();}catch(Exception ignored){}scheduleReconnect();}}}
    private void key(String k){try{JSONObject p=new JSONObject();p.put("type","key");p.put("action","tap");p.put("key",k);send(p);}catch(Exception ignored){}}
    private void combo(List<String> keys){try{JSONObject p=new JSONObject();p.put("type","combo");p.put("keys",new JSONArray(keys));send(p);}catch(Exception ignored){}}
    private void text(String s){try{JSONObject p=new JSONObject();p.put("type","text");p.put("text",s);send(p);}catch(Exception ignored){}}
    private void readControl(BufferedReader in,Socket owner){try{String line;while(connected&&socket==owner&&(line=in.readLine())!=null){try{JSONObject packet=new JSONObject(line);String type=packet.optString("type");if(type.equals("pong"))lastPong=System.currentTimeMillis();else if(type.equals("ack")){String command=packet.optString("command","command");runOnUiThread(()->{if(root!=null&&connected){if(status!=null)status.setText("Laptop received command: "+command);Toast.makeText(MainActivity.this,"Laptop received: "+command,Toast.LENGTH_SHORT).show();}});}else if(type.equals("error")){String message=packet.optString("message","Laptop command error");runOnUiThread(()->{Toast.makeText(MainActivity.this,"Key command error: "+message,Toast.LENGTH_LONG).show();if(status!=null)status.setText("Laptop error: "+message);});}}catch(Exception ignored){}}}catch(Exception ignored){}if(socket==owner&&connected){connected=false;try{owner.close();}catch(Exception ignored){}runOnUiThread(()->{if(status!=null)status.setText("Laptop connection lost. Automatically reconnecting...");});scheduleReconnect();}}
    private void receiveAudio(String host,Socket owner){AudioTrack track=null;try(DatagramSocket udp=new DatagramSocket(AUDIO_PORT)){udp.setSoTimeout(1000);int min=AudioTrack.getMinBufferSize(16000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(Math.max(min,6400)).setTransferMode(AudioTrack.MODE_STREAM).build();if(socket!=owner)return;audioTrack=track;track.play();byte[] data=new byte[4096];while(connected&&socket==owner){DatagramPacket packet=new DatagramPacket(data,data.length);try{udp.receive(packet);if(connected&&socket==owner)track.write(data,0,packet.getLength());}catch(SocketTimeoutException ignored){}}}catch(Exception ignored){}finally{if(track!=null){try{track.pause();track.flush();track.stop();}catch(Exception ignored){}track.release();if(audioTrack==track)audioTrack=null;}}}
    private void showController(String ip){backAction=()->{disconnect();};base("Remote Keyboard connected");root.addView(label("Laptop: "+ip+"   |   Connection active",16));status=label("Connected. Commands ready.",16);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);root.addView(status);root.addView(btn("Start Gesture Commands",()->startGestures()));root.addView(btn("Gesture List",()->showGestureList()));root.addView(btn("Set Your Custom Key Gesture",()->showCustom()));root.addView(btn("Open Full-Screen Keyboard",()->showKeyboard(true)));root.addView(btn("Keyboard",()->showKeyboard(false)));root.addView(btn("Voice Type (English)",()->voiceType()));root.addView(btn("Disconnect",()->disconnect()));}
    private void startGestures(){backAction=()->{gestures=false;showController("connected");};gestures=true;base("Gesture Commands ON");root.addView(label("Gesture area mein swipe, double tap aur multi-finger gestures try karo. Swipe Down + Right se gesture mode band hoga. TalkBack active hone par kuch swipes TalkBack khud pakad sakta hai.",18));root.addView(btn("Stop Gesture Commands",()->{gestures=false;showController("connected");}));GesturePad pad=new GesturePad(this);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1);root.addView(pad,new LinearLayout.LayoutParams(-1,520));}
    private void processGesture(String g){if(gestureTestMode){if(g.equals(expectedGesture)){gestureTestMode=false;Toast.makeText(this,"Gesture matched. Set Command page open ho raha hai.",Toast.LENGTH_SHORT).show();showKeyPicker();}else Toast.makeText(this,"Gesture mila: "+g+". Chuna gaya tha: "+expectedGesture,Toast.LENGTH_SHORT).show();return;}if(g.equals("Double tap")){key("ENTER");return;}if(g.equals("Two-finger tap")){key("WIN");return;}if(g.equals("Two-finger double tap")){combo(Arrays.asList("WIN","A"));return;}if(g.equals("Three-finger tap")){combo(Arrays.asList("INSERT","T"));return;}if(g.equals("Swipe Down + Right")){gestures=false;showController("connected");return;}runGesture(g);}
    private class GesturePad extends View {
        float sx,sy,ex,ey,lastX,lastY;int fingers=1;long downTime;Runnable pendingTap;int pendingTapFingers=0,pendingTapCount=0;boolean secondTapHold=false;String firstSegment=null,secondSegment=null;
        GesturePad(Context c){super(c);setBackgroundColor(0xffe8f0fe);setContentDescription("Gesture area. Perform the selected gesture here. Swipe or tap inside this area.");setFocusable(true);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);}
        private void finishTapSequence(){int count=pendingTapCount,n=pendingTapFingers;pendingTap=null;pendingTapCount=0;String g;if(n==1)g=count==1?"Single tap":count==2?"Double tap":"Triple tap";else g=fingerWord(n)+"-finger "+(count==1?"tap":count==2?"double tap":"triple tap");processGesture(g);}
        private void scheduleTapFinish(){if(pendingTap!=null)removeCallbacks(pendingTap);pendingTap=()->finishTapSequence();postDelayed(pendingTap,350);}
        @Override public boolean onTouchEvent(MotionEvent e){int a=e.getActionMasked();if(a==MotionEvent.ACTION_DOWN){sx=e.getX();sy=e.getY();lastX=sx;lastY=sy;firstSegment=null;secondSegment=null;downTime=System.currentTimeMillis();fingers=1;secondTapHold=pendingTap!=null;if(secondTapHold)removeCallbacks(pendingTap);return true;}if(a==MotionEvent.ACTION_POINTER_DOWN){fingers=Math.max(fingers,e.getPointerCount());return true;}if(a==MotionEvent.ACTION_POINTER_UP){fingers=Math.max(fingers,e.getPointerCount());return true;}if(a==MotionEvent.ACTION_MOVE){float mx=e.getX()-lastX,my=e.getY()-lastY;if(Math.abs(mx)+Math.abs(my)>25){String step=direction(mx,my);if(!step.equals("Diagonal")){if(firstSegment==null)firstSegment=step;else if(!step.equals(firstSegment)&&secondSegment==null)secondSegment=step;}lastX=e.getX();lastY=e.getY();}return true;}if(a==MotionEvent.ACTION_UP){ex=e.getX();ey=e.getY();float dx=ex-sx,dy=ey-sy;long dt=System.currentTimeMillis()-downTime;boolean still=Math.abs(dx)<65&&Math.abs(dy)<65;if(still&&dt>550){if(secondTapHold&&pendingTap!=null){removeCallbacks(pendingTap);pendingTap=null;pendingTapCount=0;String g=fingers==1?"Double tap and hold":fingerWord(fingers)+"-finger double tap and hold";processGesture(g);}else{if(pendingTap!=null){removeCallbacks(pendingTap);pendingTap=null;pendingTapCount=0;}processGesture("Long press");}return true;}if(still){if(pendingTap!=null&&pendingTapFingers==fingers){pendingTapCount++;scheduleTapFinish();return true;}if(pendingTap!=null){removeCallbacks(pendingTap);finishTapSequence();}pendingTapFingers=fingers;pendingTapCount=1;scheduleTapFinish();return true;}if(pendingTap!=null){removeCallbacks(pendingTap);finishTapSequence();}String d=direction(dx,dy);String g;if(fingers>1)g=fingerWord(fingers)+"-finger swipe "+d.toLowerCase(Locale.US);else if(firstSegment!=null&&secondSegment!=null)g="Swipe "+firstSegment+" + "+secondSegment;else g=diagonalOrStraight(dx,dy);processGesture(g);return true;}return true;}
    }
    private String fingerWord(int n){return n==2?"Two":n==3?"Three":n==4?"Four":String.valueOf(n);}
    private String direction(float dx,float dy){if(Math.abs(dx)>Math.abs(dy)*1.35f)return dx>0?"Right":"Left";if(Math.abs(dy)>Math.abs(dx)*1.35f)return dy>0?"Down":"Up";return "Diagonal";}
    private String diagonalOrStraight(float dx,float dy){if(Math.abs(dx)<65)return "Swipe "+(dy>0?"Down":"Up");if(Math.abs(dy)<65)return "Swipe "+(dx>0?"Right":"Left");return "Swipe "+(dy<0?"Up":"Down")+" + "+(dx<0?"Left":"Right");}
    private void runGesture(String g){
        if(g.equals("Swipe Left + Right")){key("TAB");return;}if(g.equals("Swipe Right + Left")){combo(Arrays.asList("SHIFT","TAB"));return;}
        if(g.equals("Swipe Down + Left")){combo(Arrays.asList("ALT","F4"));return;}
        if(g.equals("Swipe Right + Down")){combo(Arrays.asList("WIN","D"));return;}
        if(g.equals("Swipe Left + Up")){key("H");return;}
        if(g.equals("Swipe Up + Right")){combo(Arrays.asList("SHIFT","H"));return;}
        if(g.equals("Swipe Down + Up")){key("DOWN");return;}if(g.equals("Swipe Up + Down")){key("UP");return;}
        if(g.equals("Swipe Right + Up")){voiceType();return;}
        String v=custom.get(g);if(v!=null){String[] ks=v.split("\\+");combo(Arrays.asList(ks));}
    }
    private void showGestureList(){backAction=()->showController("connected");base("Gesture List - TalkBack");root.addView(label("Common TalkBack gestures ki list. Gesture chuno, phir test page par perform karo. Multi-finger gestures ka support phone aur TalkBack version par depend karta hai.",16));String section="";for(String g:GESTURES){String next=g.startsWith("Two-")?"Two-finger gestures":g.startsWith("Three-")?"Three-finger gestures":g.startsWith("Four-")?"Four-finger gestures":(g.equals("Long press")||g.equals("Double tap and hold"))?"Press and hold":"One-finger gestures";if(!next.equals(section)){section=next;root.addView(label(section,19));}root.addView(btn(g,()->{assigningGesture=g;customSetupOrigin=false;showGestureTest(g);}));}root.addView(btn("Back",()->showController("connected")));}
    private void showCustom(){backAction=()->showController("connected");base("Set Your Custom Key Gesture");root.addView(label("Pehle koi aisa gesture chuno jo pehle se kisi command ke liye set nahi hai.",15));for(String g:GESTURES){if(isReserved(g))continue;root.addView(btn(g,()->{assigningGesture=g;customSetupOrigin=true;showGestureTest(g);}));}root.addView(btn("Back",()->showController("connected")));}
    private boolean isReserved(String g){return g.equals("Double tap")||g.equals("Two-finger double tap")||g.equals("Swipe Down + Right")||g.equals("Swipe Left + Right")||g.equals("Swipe Right + Left")||g.equals("Swipe Down + Left")||g.equals("Swipe Right + Down")||g.equals("Swipe Left + Up")||g.equals("Swipe Up + Right")||g.equals("Swipe Down + Up")||g.equals("Swipe Up + Down")||g.equals("Swipe Right + Up")||g.equals("Two-finger tap")||g.equals("Three-finger tap");}
    private void showGestureTest(String g){backAction=()->{gestureTestMode=false;if(customSetupOrigin)showCustom();else showGestureList();};gestureTestMode=true;expectedGesture=g;base("Test: "+g);root.addView(label("Neeche gesture area mein chuna hua gesture karo. Agar TalkBack swipe ko apne control mein le raha hai, to is test ke liye TalkBack ko temporary pause karna pad sakta hai. Match hote hi key selection khulega.",18));GesturePad test=new GesturePad(this);root.addView(test,new LinearLayout.LayoutParams(-1,520));root.addView(btn("Back",()->{gestureTestMode=false;if(customSetupOrigin)showCustom();else showGestureList();}));}
    private void showKeyPicker(){backAction=()->showGestureTest(assigningGesture);base("Set Command - Choose laptop keys");root.addView(label("Ek ya kai keys chuno. Phir Save dabao.",15));chosenKeys.clear();for(String k:KEY_NAMES){CheckBox cb=new CheckBox(this);cb.setText(k);cb.setOnCheckedChangeListener((v,on)->{if(on){if(chosenKeys.size()<5)chosenKeys.add(k);else v.setChecked(false);}else chosenKeys.remove(k);});root.addView(cb);}root.addView(btn("Save",()->{if(assigningGesture!=null&&!chosenKeys.isEmpty()){custom.put(assigningGesture,String.join("+",chosenKeys));saveCustom();}if(customSetupOrigin)showCustom();else showGestureList();}));root.addView(btn("Back",()->showGestureTest(assigningGesture)));}
    private void saveCustom(){SharedPreferences.Editor e=prefs.edit();for(String k:custom.keySet())e.putString(k,custom.get(k));e.apply();}
    private void loadCustom(){for(String g:GESTURES){String v=prefs.getString(g,null);if(v!=null)custom.put(g,v);}}
    private void showKeyboard(boolean full){backAction=()->showController("connected");base(full?"Full-Screen Keyboard":"Keyboard");String[][] rows={{"ESC","F1","F2","F3","F4","F5","F6","F7","F8","F9","F10","F11","F12"},{"1","2","3","4","5","6","7","8","9","0","BACKSPACE"},{"Q","W","E","R","T","Y","U","I","O","P"},{"A","S","D","F","G","H","J","K","L","ENTER"},{"SHIFT","Z","X","C","V","B","N","M","CTRL"},{"WIN","ALT","SPACE","LEFT","UP","DOWN","RIGHT","TAB","INSERT"}};
        for(String[] row:rows){LinearLayout line=new LinearLayout(this);line.setOrientation(0);for(String k:row){Button b=new Button(this);b.setText(k.equals("BACKSPACE")?"⌫":k.equals("SPACE")?"SPACE":k);b.setTextSize(10);b.setPadding(1,2,1,2);b.setContentDescription("Send "+k+" key to laptop");b.setOnClickListener(v->{key(k);v.announceForAccessibility(k+" key pressed");});line.addView(b,new LinearLayout.LayoutParams(0,58,1));}root.addView(line);}
        root.addView(btn("Voice Type (English)",()->voiceType()));root.addView(btn("Custom Gestures",()->showCustom()));root.addView(btn("Back",()->showController("connected")));
    }
    private void voiceType(){if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},52);return;}startVoiceRecognition();}
    private void startVoiceRecognition(){if(!SpeechRecognizer.isRecognitionAvailable(this)){Toast.makeText(this,"Speech recognition unavailable",Toast.LENGTH_LONG).show();return;}Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"en-IN");i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,"en-IN");i.putExtra(RecognizerIntent.EXTRA_PROMPT,"Speak English words to type on laptop");startActivityForResult(i,51);}
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults){super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==52){if(grantResults.length>0&&grantResults[0]==PackageManager.PERMISSION_GRANTED)startVoiceRecognition();else Toast.makeText(this,"Microphone permission is needed for voice typing.",Toast.LENGTH_LONG).show();}}
    @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==51&&c==RESULT_OK&&d!=null){ArrayList<String>a=d.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);if(a!=null&&!a.isEmpty()){String spoken=a.get(0);if(containsDevanagari(spoken)){Toast.makeText(this,"Please speak in English or Roman words and try again.",Toast.LENGTH_LONG).show();}else text(spoken);}}}
    private boolean containsDevanagari(String value){for(int i=0;i<value.length();i++){char ch=value.charAt(i);if(ch>=0x0900&&ch<=0x097F)return true;}return false;}
    private void disconnect(){autoReconnect=false;gestures=false;connected=false;try{if(socket!=null)socket.close();}catch(Exception ignored){}socket=null;writer=null;lastIp=null;showLogin();}
    @Override public void onBackPressed(){if(backAction!=null){backAction.run();}else super.onBackPressed();}
    @Override protected void onDestroy(){disconnect();heartbeat.shutdownNow();io.shutdownNow();super.onDestroy();}
}
