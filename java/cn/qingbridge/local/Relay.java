package cn.qingbridge.local;

import android.app.*;
import android.content.*;
import android.os.*;
import android.graphics.*;
import android.net.Uri;
import android.provider.MediaStore;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.*;
import java.io.*;
import java.net.*;
import org.json.*;
import static cn.qingbridge.local.Wire.*;

public final class Relay extends Service {
    static volatile String action="",status="准备好后，先连接 ChatGPT。",challenge="",pin="",model="";
    static volatile boolean failed,needPin,running,welcome,askStart;
    static volatile int count;
    static volatile Bitmap qr;
    static volatile Uri temporaryQR;
    static volatile String[] available=new String[0];
    static volatile long revision;
    static volatile Relay current;
    volatile boolean cancelled;
    Thread worker;
    static synchronized void changed(){revision++;}
    static void message(String s,boolean bad){status=s;failed=bad;changed();}
    static String describe(Exception e){
        if(e instanceof Problem)return e.getMessage();
        if(e instanceof UnknownHostException)return "无法连接服务，请检查手机网络和服务可用性。";
        if(e instanceof SocketTimeoutException)return "连接超时，请稍后重试。";
        if(e instanceof javax.net.ssl.SSLException)return "无法建立安全连接，请检查网络和系统时间。";
        if(e instanceof IOException)return "网络连接中断，请检查网络后重试。";
        if(e instanceof JSONException)return "服务响应格式与预期不同，已暂停。";
        if(e instanceof java.security.GeneralSecurityException)return "本机身份或安全存储校验失败。";
        return "操作未完成（"+e.getClass().getSimpleName()+"），请重试。";
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){
        super.onCreate();
        NotificationChannel channel=new NotificationChannel("link","本机消息连接",NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    Notification notice(String s){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,Main.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,Relay.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,"link").setSmallIcon(R.drawable.notice).setContentTitle("青桥 · 本机连接")
            .setContentText(s).setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_SERVICE)
            .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon)null,"停止",stop).build()).build();
    }
    @Override public int onStartCommand(Intent i,int flags,int id){
        String op=i==null?"stop":i.getAction();
        if("stop".equals(op)){halt();return START_NOT_STICKY;}
        if(worker!=null&&worker.isAlive())return START_NOT_STICKY;
        current=this; cancelled=false;action=op;running=true;failed=false;askStart=false;
        startForeground(71,notice(op.equals("listen")?"正在接收你的微信私聊文字":"正在建立连接，点此返回"));
        message("正在准备连接…",false);
        String account=i.getStringExtra("account");
        worker=new Thread(()->{
            try {
                if(op.equals("login"))login(account);
                else if(op.equals("logout"))logout();
                else if(op.equals("models"))loadModels();
                else if(op.equals("wx"))linkWx();
                else if(op.equals("pair"))poll(true);
                else if(op.equals("listen"))poll(false);
            }catch(Exception e){if(!cancelled&&current==this)message(describe(e),true);}
            finally{new Handler(Looper.getMainLooper()).post(()->{if(current==this&&!cancelled)finishWork();});}
        },"QingBridge");
        worker.start();
        return START_NOT_STICKY;
    }
    void check()throws InterruptedException{
        if(cancelled||current!=this||Thread.currentThread().isInterrupted())throw new InterruptedException();
    }
    synchronized void save(JSONObject d)throws Exception{check(); Vault.save(d);changed();}
    void update(String s)throws InterruptedException{check();message(s,false);}
    synchronized void halt(){
        if(current==this){cancelled=true;if(worker!=null)worker.interrupt();message("已停止，手机不会继续收发消息。",false);finishWork();}
        else stopSelf();
    }
    static synchronized void deletePicture(Context c){
        Uri u=temporaryQR;temporaryQR=null;
        if(u!=null){try{c.getContentResolver().delete(u,null,null);}catch(Exception ignored){}}
    }
    void finishWork(){
        deletePicture(this);
        running=false; action=""; challenge="";pin="";needPin=false;qr=null;current=null;changed();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){if(current==this)halt();super.onDestroy();}

    void login(String id)throws Exception{
        JSONObject d=Vault.getAll(this),profiles=d.getJSONObject("profiles");
        JSONObject prev=id==null?null:profiles.optJSONObject(id);
        update("请在浏览器完成授权，然后回到青桥。");
        JSONObject p=Login.signIn(prev,d.getString("host"),new Login.Events(){
            @Override public void check()throws Exception{Relay.this.check();}
            @Override public void open(String url)throws Exception{
                check();startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
            @Override public void issued(String client)throws Exception{
                check(); update("正在验证账号…");
                if(prev==null){
                    if(profiles.has(client))throw new Problem("此连接已存在，请选择原账号重新登录。");
                    profiles.put(client,obj("client_id",client));save(d);
                }
            }
        });
        String client=p.getString("client_id");
        profiles.put(client,p);d.put("active",client);d.remove("model");available=new String[0];model="";
        if(plan(p)&&!d.optBoolean("welcomed")){welcome=true;d.put("welcomed",true);}
        save(d);
        if(!plan(p)){update("账号已登录。还需单独同意使用 ChatGPT 套餐。");return;}
        loadModels();
    }
    void logout()throws Exception{
        JSONObject d=Vault.getAll(this),p=Vault.profile(d);if(p==null)return;
        boolean revoked=Login.revoke(p);
        d.getJSONObject("profiles").put(p.getString("client_id"),Vault.withoutTokens(p));
        d.remove("model");save(d);available=new String[0];model="";
        update(revoked?"已退出 ChatGPT。":"已清除本机登录信息。远程撤销未确认，请在 ChatGPT 设置中断开连接。");
    }
    JSONObject valid(JSONObject root)throws Exception{
        JSONObject p=Vault.profile(root);
        if(!plan(p))throw new Problem("请先完成 ChatGPT 套餐授权。");
        JSONObject next;
        try{next=Login.refresh(p);}catch(Problem e){
            if(e.status==401){root.getJSONObject("profiles").put(p.getString("client_id"),Vault.withoutTokens(p));save(root);}
            throw e;
        }
        if(next!=p){root.getJSONObject("profiles").put(next.getString("client_id"),next);save(root);}
        if(!plan(next))throw new Problem("请重新授权使用 ChatGPT 套餐。");
        return next;
    }
    void loadModels()throws Exception{
        update("正在检查此账号能用的模型…");
        JSONObject d=Vault.getAll(this),p=valid(d);
        ArrayList<String> choices=models(get(API+"/models",p.getString("access_token")));
        check();available=choices.toArray(new String[0]);
        String m=str(d,"model");if(!choices.contains(m))m=choices.get(0);
        d.put("model",m);model=m;save(d);
        update(d.has("owner")?"两项授权已就绪。点击下方按钮开始接收。":"套餐已连接，可以继续绑定微信。");
    }
    static Bitmap qrBitmap(String raw)throws Exception{
        if(raw.startsWith("data:image/")){
            int comma=raw.indexOf(',');
            if(comma<0||!raw.substring(0,comma).endsWith(";base64"))throw new Problem("二维码图片格式不支持。");
            byte[] b=Base64.getMimeDecoder().decode(raw.substring(comma+1));
            BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(b,0,b.length,o);
            if(o.outWidth<1||o.outHeight<1||o.outHeight>2048||o.outWidth>2048)throw new Problem("二维码图片无效。");
            Bitmap img=BitmapFactory.decodeByteArray(b,0,b.length);if(img!=null)return img;
            throw new Problem("二维码无法读取。");
        }
        URI link=new URI(raw);String h=link.getHost();
        if(h==null||!("https".equals(link.getScheme())&&("weixin.qq.com".equals(h)||h.endsWith(".weixin.qq.com")||"weixin110.qq.com".equals(h))))
            throw new Problem("微信二维码内容校验失败。");
        BitMatrix m=new QRCodeWriter().encode(raw,BarcodeFormat.QR_CODE,720,720);
        int[] px=new int[720*720];
        for(int y=0;y<720;y++)for(int x=0;x<720;x++)px[720*y+x]=m.get(x,y)?0xff101413:0xffffffff;
        return Bitmap.createBitmap(px,720,720,Bitmap.Config.ARGB_8888);
    }
    void linkWx()throws Exception{
        JSONObject d=Vault.getAll(this);
        if(d.has("wx"))throw new Problem("请先清除已有微信连接。");
        update("正在向微信申请本次连接码…");
        String base=WX,url="/ilink/bot/get_bot_qrcode?bot_type=3";
        JSONObject start;
        try{start=wechat(base,url,obj("local_token_list",new JSONArray()),null);}
        catch(Problem e){if(e.status!=405)throw e;start=wechat(base,url,null,null);}
        String code=str(start,"qrcode");
        if(code.isEmpty())throw new Problem("微信未签发二维码，请检查 ClawBot 可用性。");
        Bitmap b=qrBitmap(start.getString("qrcode_img_content"));check();qr=b;
        update("请用自己的微信扫码并确认，二维码短时有效。");
        long end=Login.now()+190;
        String verification="";
        while(Login.now()<end){
            check();String path="/ilink/bot/get_qrcode_status?qrcode="+enc(code);
            if(!verification.isEmpty())path+="&verify_code="+enc(verification);
            verification="";
            JSONObject r;
            try{r=wechat(base,path,null,null);}catch(SocketTimeoutException timeout){continue;}
            check();String state=str(r,"status");
            if(state.equals("confirmed")||state.equals("binded")){
                String token=str(r,"bot_token");
                if(token.isEmpty())throw new Problem("微信没有返回机器人授权，请查看微信确认页。");
                String scanner=str(r,"ilink_user_id");
                d.put("wx",obj("token",token,"base",wxBase(str(r,"baseurl")),"scanner",scanner));
                d.remove("owner");d.remove("seen");d.remove("cursor");save(d);
                qr=null;deletePicture(this);poll(true);return;
            }else if("scaned_but_redirect".equals(state)){
                base=wxBase("https://"+r.getString("redirect_host"));
            }else if("scaned".equals(state)||"scanned".equals(state)){
                update("已扫码，请在微信中确认连接。");
            }else if(state.contains("need_verifycode")||"verify_code".equals(state)||r.optBoolean("need_verify_code",false)){
                pin="";needPin=true;update("微信要求核对数字，请仅输入本次 ClawBot 连接页面显示的数字。");
                while(pin.isEmpty()&&Login.now()<end){check();Thread.sleep(250);}
                verification=pin;pin="";needPin=false;changed();
            }else if(state.equals("binded_redirect")){
                throw new Problem("微信提示已绑定其他实例，请在微信内核对，未改动原连接。");
            }else if(state.equals("expired")||state.equals("canceled")||state.equals("cancelled")){
                throw new Problem("二维码已失效，请重新申请。");
            }else if(!state.equals("wait")){
                throw new Problem("微信需要额外确认，请按微信官方页面提示处理。");
            }
            Thread.sleep(1050);
        }
        throw new Problem("扫码等待超时，请重新申请。");
    }
    void poll(boolean pair)throws Exception{
        JSONObject d=Vault.getAll(this);
        JSONObject wx=d.getJSONObject("wx");
        String base=wx.getString("base"),token=wx.getString("token"),owner=str(d,"owner");
        if(pair&&!owner.isEmpty())throw new Problem("已有绑定，已停止重新配对。");
        if(!pair&&owner.isEmpty())throw new Problem("请完成配对后再启动。");
        if(!pair){valid(d);if(str(d,"model").isEmpty())throw new Problem("请先选择模型。");}
        int pairAttempts=0;
        String code=pair?String.format(Locale.ROOT,"%06d",RNG.nextInt(1000000)):"";
        long start=Login.now(),until=start+600;
        if(pair){action="pair";challenge=code;update("请在 10 分钟内，向刚连接的微信机器人发送下方六位数字。");}
        else{count=0;update("正在连接微信消息通道…");}
        JSONArray history=new JSONArray();
        JSONArray seen=d.optJSONArray("seen");if(seen==null)seen=new JSONArray();
        HashSet<String> ledger=new HashSet<>();
        for(int i=0;i<seen.length();i++)ledger.add(seen.optString(i));
        int failures=0;boolean online=false;
        while(!pair||Login.now()<until){
            check();
            String cursor=str(d,"cursor");
            JSONObject resp;
            try{
                resp=wechat(base,"/ilink/bot/getupdates",obj("get_updates_buf",cursor,"base_info",baseInfo()),token);
                if(!online&&!pair){update("已连接。现在可以给微信机器人发文字了。");online=true;}
                failures=0;
            }catch(SocketTimeoutException normal){if(!pair&&!online){update("等待微信消息中。");online=true;}continue;}
            catch(IOException e){
                if(++failures>=6)throw e;
                online=false;update("连接中断，正在尝试恢复…");Thread.sleep(Math.min(30000,1200<<failures));continue;
            }
            check();
            if(pair&&Login.now()>=until)break;
            String next=str(resp,"get_updates_buf");JSONArray msgs=resp.optJSONArray("msgs");
            if(!next.isEmpty())d.put("cursor",next);
            StringBuilder text=new StringBuilder();String ctx="",id="";
            boolean dirty=!next.isEmpty()&&!cursor.equals(next);
            for(int i=0;msgs!=null&&i<msgs.length();i++){
                JSONObject msg=msgs.optJSONObject(i);String txt=userText(msg);if(txt.isEmpty())continue;
                if(pair){
                    if(txt.matches("[0-9]{6}")&&++pairAttempts>10)throw new Problem("配对尝试次数较多，已关闭本次配对。");
                    if(pairing(msg,str(wx,"scanner"),code)){
                        d.put("owner",msg.getString("from_user_id"));d.put("paired",System.currentTimeMillis());
                        d.put("seen",new JSONArray().put(keyFor(msg)));save(d);
                        challenge="";askStart=true;update("配对成功。确认后将只回复这个微信账号。");return;
                    }
                    continue;
                }
                String key=accept(msg,owner,(start-3L)*1000L,ledger,seen);
                if(key.isEmpty())continue;
                dirty=true;
                if(id.isEmpty())id="qing-"+key.substring(0,30);
                ctx=msg.getString("context_token");
                if(text.length()<6200){if(text.length()>0)text.append('\n');text.append(clip(txt,6000));}
            }
            if(dirty){d.put("seen",seen);save(d);}
            if(text.length()==0){Thread.sleep(700);continue;}
            String question=clip(text.toString(),6000);
            String response;
            if(question.equals("/清空")){
                history=new JSONArray();response="已清空本次连接的对话上下文。";
            }else{
                update("正在生成回复…");JSONObject p=valid(d);
                String prompt=makeInput(d.getString("model"),history,question).toString();
                check();response=network(API+"/responses",prompt,p.getString("access_token"),false,true);
                response=clip(response,1500);
                history.put(obj("role","user","content",question));history.put(obj("role","assistant","content",response));
                while(history.length()>8)history.remove(0);
            }
            check();wechat(base,"/ilink/bot/sendmessage",outgoing(owner,ctx,id,response),token);
            count++;update("已提交 "+count+" 条回复，正在等待新消息。");
        }
        throw new Problem("配对已超时，没有新增绑定。请重新申请配对码。");
    }
}
