package cn.qingbridge.local;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;
import static cn.qingbridge.local.Wire.*;

public final class Main extends Activity {
    private static final int BG=0xfff3f7f6, INK=0xff0c2e2a, MUTED=0xff536965, BRAND=0xff007357,
        MINT=0xffdaf6e9, DARK=0xff063c35, GREY=0xffe8efed, WHITE=0xffffffff, ERROR=0xffa63927;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private long seen=-1;
    private ScrollView screen;private LinearLayout stack;
    private String afterNotify;
    private boolean pending;
    private final Runnable watch=new Runnable(){
        public void run(){
            if(isFinishing()||isDestroyed())return;
            if(seen!=Relay.revision)draw();
            handler.postDelayed(this,400);
        }
    };
    int d(int x){return Math.round(getResources().getDisplayMetrics().density*x);}
    public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        screen=new ScrollView(this);
        screen.setFillViewport(true);screen.setBackgroundColor(BG);screen.setClipToPadding(false);
        if(Build.VERSION.SDK_INT>=35)screen.setOnApplyWindowInsetsListener((view,insets)->{
            Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            view.setPadding(b.left,b.top,b.right,b.bottom);return insets;
        });
        stack=new LinearLayout(this);stack.setOrientation(LinearLayout.VERTICAL);
        screen.addView(stack,new ScrollView.LayoutParams(-1,-2));setContentView(screen);
        draw();
    }
    @Override protected void onStart(){super.onStart();handler.removeCallbacks(watch);handler.post(watch);}
    @Override protected void onStop(){handler.removeCallbacks(watch);super.onStop();}
    @Override public void onConfigurationChanged(android.content.res.Configuration c){super.onConfigurationChanged(c);draw();}
    LinearLayout.LayoutParams lp(int w,int h,int top){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(w,h);p.topMargin=d(top);return p;
    }
    GradientDrawable box(int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(d(radius));return g;
    }
    LinearLayout row(LinearLayout p,int top){
        LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);v.setOrientation(LinearLayout.HORIZONTAL);
        p.addView(v,lp(-1,-2,top));return v;
    }
    LinearLayout card(int bg){
        LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);
        v.setBackground(box(bg,22));v.setPadding(d(19),d(18),d(19),d(18));stack.addView(v,lp(-1,-2,13));return v;
    }
    TextView label(LinearLayout p,String value,int sp,int color,boolean strong,int top){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);
        t.setIncludeFontPadding(false);t.setLineSpacing(d(2),1.07f);
        if(strong)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        p.addView(t,lp(-2,-2,top));return t;
    }
    void fill(View v){LinearLayout.LayoutParams l=(LinearLayout.LayoutParams)v.getLayoutParams();l.width=0;l.weight=1;}
    TextView button(LinearLayout p,String value,int bg,int fg,int top,Runnable click){
        TextView v=label(p,value,16,fg,true,top);
        v.setGravity(Gravity.CENTER);v.setPadding(d(10),d(11),d(10),d(11));v.setMinHeight(d(49));
        v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2286cca3),box(bg,14),null));
        v.getLayoutParams().width=-1;
        v.setClickable(true);v.setFocusable(true);v.setOnClickListener(vi->click.run());return v;
    }
    void link(LinearLayout p,String title,Runnable f){
        TextView v=label(p,title,14,BRAND,true,3);
        v.setPadding(d(2),d(11),d(6),d(9));v.setMinHeight(d(44));v.setFocusable(true);v.setOnClickListener(vi->f.run());
    }
    void section(LinearLayout v,String n,String title,boolean done){
        LinearLayout r=row(v,0);
        TextView circle=label(r,n,14,done?WHITE:BRAND,true,0);
        circle.setBackground(box(done?BRAND:MINT,30));circle.setGravity(Gravity.CENTER);circle.setLayoutParams(lp(d(30),d(30),0));
        TextView h=label(r,title,18,INK,true,0);h.setPadding(d(10),0,0,0);fill(h);
        if(done)label(r,"已连接",13,BRAND,true,0);
    }
    void summary(){
        LinearLayout bar=row(stack,0);
        ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.icon);logo.setBackground(box(DARK,12));logo.setClipToOutline(true);
        bar.addView(logo,lp(d(34),d(34),0));
        TextView title=label(bar,"青桥",22,INK,true,0);title.setPadding(d(10),0,0,0);fill(title);
        link(bar,"使用说明",this::info);
        boolean listening=Relay.running&&Relay.action.equals("listen");
        LinearLayout hero=card(DARK);hero.setPadding(d(21),d(20),d(21),d(21));
        LinearLayout line=row(hero,0);
        TextView tag=label(line,"微信   /   ChatGPT",14,0xffb6dcd1,true,0);fill(tag);
        TextView state=label(line,listening?"●  运行中":Relay.running?"●  连接中":"●  未运行",13,listening?0xff80f9bf:0xffd1e7e1,false,0);
        state.setPadding(d(8),d(5),d(8),d(5));state.setBackground(box(0x18ffffff,12));
        label(hero,listening?"仅为你回复":Relay.running?"正在连接":Relay.failed?"连接已暂停":"微信里的 GPT",26,WHITE,true,12);
        String summary=Relay.status;
        if("准备好后，先连接 ChatGPT。".equals(summary))try{
            JSONObject root=Vault.getAll(this);
            if(root.has("owner")&&plan(Vault.profile(root)))summary="已保留本机配对。开启回复后才会接收消息。";
            else if(plan(Vault.profile(root)))summary="已保留 ChatGPT 授权，请继续连接。";
        }catch(Exception ignored){}
        label(hero,summary,15,Relay.failed?0xffffcdb2:0xffcee5de,false,9);
        if(Relay.running)button(hero,listening?"停止回复":"取消连接",0xffe1f7ee,DARK,15,()->{
            Relay current=Relay.current;if(current!=null)current.halt();
        });
        if(Relay.failed)link(stack,"查看 ChatGPT 用量",this::usage);
    }
    void draw(){
        seen=Relay.revision;
        stack.removeAllViews();
        int padding=Math.max(d(17),(getResources().getDisplayMetrics().widthPixels-d(510))/2);
        stack.setPadding(padding,d(12),padding,d(36));
        summary();
        try{
            JSONObject data=Vault.getAll(this),p=Vault.profile(data);
            String id=str(data,"active"),m=str(data,"model");
            boolean signed=!str(p,"access_token").isEmpty(),allowed=plan(p),ready=allowed&&!m.isEmpty();
            boolean bound=!str(data,"owner").isEmpty(),busy=Relay.running;
            if(busy&&Relay.qr!=null){
                LinearLayout box=card(WHITE);section(box,"2","微信扫码",false);
                ImageView img=new ImageView(this);img.setImageBitmap(Relay.qr);img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                img.setContentDescription("本次微信机器人连接码");box.addView(img,lp(-1,d(226),4));
                label(box,"仅限自己扫码，不要把二维码发给别人。",14,MUTED,false,2);
                if(Relay.needPin)button(box,"输入微信显示的配对数字",BRAND,WHITE,10,this::verify);
                if(Relay.temporaryQR==null)button(box,"临时保存到本机相册",GREY,INK,10,this::saveQR);
                else label(box,"在微信「扫一扫」里选择相册图片。连接结束时将尝试删除临时图片。",14,BRAND,false,11);
                return;
            }
            if(busy&&!Relay.challenge.isEmpty()){
                LinearLayout box=card(WHITE);section(box,"2","确认本人微信",false);
                TextView code=label(box,Relay.challenge,36,BRAND,true,16);code.setLetterSpacing(.18f);
                code.setGravity(Gravity.CENTER);code.setBackground(box(MINT,16));code.setPadding(0,d(18),0,d(18));code.getLayoutParams().width=-1;
                label(box,"只把这串数字发给你刚连接的微信机器人。配对成功后，回到青桥开启回复。",15,MUTED,false,14);return;
            }
            if(ready&&bound&&!busy){
                button(stack,"开启微信回复",BRAND,WHITE,15,this::startDialog);
            }
            if(busy&&Relay.action.equals("listen")){
                LinearLayout box=card(WHITE);section(box,"✓","正在使用 ChatGPT 套餐",true);
                label(box,"当前模型  "+m,15,INK,true,14);
                label(box,"请保留后台任务。上滑清除应用或系统省电限制可能中断连接。发 /清空 可重置上下文。单独的六位数字会忽略。",15,MUTED,false,11);
                link(box,"管理用量",this::usage);return;
            }
            LinearLayout open=card(WHITE);
            section(open,"1","ChatGPT 账号",allowed);
            if(!signed){
                label(open,"在系统浏览器里登录，确认使用套餐额度。无需填写 API 密钥。",15,MUTED,false,12);
                if(!busy)button(open,"Continue with ChatGPT",0xff151818,WHITE,15,()->launch("login",id.isEmpty()?null:id));
            }else{
                label(open,identity(p),15,INK,true,12);
                label(open,allowed?"使用 ChatGPT 套餐"+(m.isEmpty()?"":"  ·  "+m):"尚未授予套餐使用权限。",14,MUTED,false,7);
                if(!busy&&!allowed)button(open,"授权使用套餐",BRAND,WHITE,12,()->launch("login",id));
                if(!busy&&allowed)button(open,m.isEmpty()?"获取可用模型":"选择模型",GREY,INK,12,this::pickModel);
                link(open,"管理用量",this::usage);
            }
            if(!busy&&(signed||data.getJSONObject("profiles").length()>0))
                link(open,"账号管理与重新授权",this::accounts);
            LinearLayout wx=card(WHITE);section(wx,"2","微信机器人",bound);
            label(wx,bound?"仅处理已配对账号发给机器人的私聊文字。":!ready?"请先完成上面的账号授权并选择模型。":data.has("wx")?"微信已授权。继续配对，核实你的微信账号。":"使用微信的 ClawBot 接口。请用自己的微信扫码，按提示完成配对。",15,MUTED,false,12);
            if(!busy&&ready&&!bound)button(wx,data.has("wx")?"获取配对码":"获取微信二维码",BRAND,WHITE,14,()->launch(data.has("wx")?"pair":"wx",null));
            if(!busy&&data.has("wx"))link(wx,"清除本机微信连接",this::clearWechat);
            label(stack,"本机运行  ·  独立对话  ·  第三方个人工具",13,MUTED,false,18).setGravity(Gravity.CENTER);
            if(!busy&&Relay.welcome&&allowed){
                Relay.welcome=false;new AlertDialog.Builder(this).setTitle("正在使用 ChatGPT 套餐")
                  .setMessage("有效请求将使用你的套餐额度。你可以到 ChatGPT 的用量设置中查看和管理额度。此工具不会同步 ChatGPT 里的对话或记忆。")
                  .setPositiveButton("知道了",null).show();
            }else if(!busy&&Relay.askStart&&bound&&ready){
                Relay.askStart=false;startDialog();
            }
        }catch(Exception e){label(stack,"本机加密存储暂不可用，请解锁设备后重试。",16,ERROR,false,22);}
    }
    String identity(JSONObject p){
        String name=str(p,"email");return name.isEmpty()?"本机账号":name;
    }
    void usage(){
        try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/settings/usage")));}
        catch(Exception e){toast("请在 ChatGPT 设置中打开「用量」。");}
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    void launch(String op,String account){
        if(Relay.running||pending)return;
        if(op.equals("listen")&&Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED&&!asked){
            asked=true;afterNotify=op;requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},7);return;
        }
        pending=true;
        try{
            startForegroundService(new Intent(this,Relay.class).setAction(op).putExtra("account",account));
            screen.scrollTo(0,0);
        }catch(Exception e){Relay.message("系统未允许启动，请保持应用在前台再试。",true);}
        finally{handler.postDelayed(()->pending=false,900);}
    }
    boolean asked;
    @Override public void onRequestPermissionsResult(int req,String[] permissions,int[] results){
        super.onRequestPermissionsResult(req,permissions,results);
        if(req==7&&afterNotify!=null){String op=afterNotify;afterNotify=null;launch(op,null);}
    }
    void startDialog(){
        new AlertDialog.Builder(this).setTitle("只回复你的微信私聊")
            .setMessage("开启后，你发给这个机器人的文字和最近四轮上下文会发送到 OpenAI，回答自动发回你的微信。会使用套餐额度，若已允许应用使用点数，也可能消耗点数。\n\n请勿发送个人隐私或密码。可随时在应用或通知栏停止。")
            .setNegativeButton("暂不开启",null).setPositiveButton("开启回复",(a,b)->launch("listen",null)).show();
    }
    void info(){
        new AlertDialog.Builder(this).setTitle("青桥  1.0")
            .setMessage("这是个人使用的第三方工具。它在手机上连接微信 iLink 和 OpenAI，需要两个服务都能正常访问。\n\n连接时请在官方页面确认授权。体验取决于你的账号、地区及微信版本。遇到服务拒绝，请按官方提示处理。\n\n手机只在运行期间保留对话上下文。授权信息、配对关系和去重标识加密保存在本机。运行时请保持联网，系统可能暂停后台服务。\n\n可在本机清除微信连接，在微信中解除绑定，在 ChatGPT 设置里撤销青桥的权限。")
            .setPositiveButton("知道了",null).setNeutralButton("开源声明",(a,b)->licenses()).show();
    }
    void licenses(){
        try{
            String s=read(getAssets().open("NOTICES.txt"),50000)+"\n"+read(getAssets().open("Apache-2.0.txt"),50000);
            new AlertDialog.Builder(this).setTitle("开源声明").setMessage(s).setPositiveButton("关闭",null).show();
        }catch(Exception ignored){}
    }
    void pickModel(){
        String[] items=Relay.available;
        if(items.length==0){launch("models",null);return;}
        new AlertDialog.Builder(this).setTitle("可用模型").setItems(items,(x,k)->{
            try{
                if(Relay.running)return;
                JSONObject d=Vault.getAll(this);d.put("model",items[k]);Vault.save(d);
                Relay.model=items[k];Relay.changed();
            }catch(Exception e){toast("模型保存失败。");}
        }).setNeutralButton("刷新列表",(a,b)->launch("models",null)).show();
    }
    void accounts(){
        try{
            JSONObject d=Vault.getAll(this),ps=d.getJSONObject("profiles");ArrayList<String> ids=new ArrayList<>();
            ArrayList<String> labels=new ArrayList<>();Iterator<String> iter=ps.keys();
            while(iter.hasNext()){
                String id=iter.next();ids.add(id);JSONObject p=ps.getJSONObject(id);
                labels.add((str(d,"active").equals(id)?"当前 · ":"")+identity(p)+"  #"+ids.size()+"\n"+(plan(p)?"使用此账号":"继续授权"));
            }
            labels.add("添加账号");labels.add("重新授权当前账号");
            if(!str(Vault.profile(d),"access_token").isEmpty())labels.add("退出当前账号");
            new AlertDialog.Builder(this).setTitle("本机账号").setItems(labels.toArray(new String[0]),(dialog,k)->{
                try{
                    if(Relay.running)return;
                    if(k==ids.size())launch("login",null);
                    else if(k==ids.size()+1)launch("login",str(d,"active").isEmpty()?null:str(d,"active"));
                    else if(k==ids.size()+2)launch("logout",null);
                    else{
                        String id=ids.get(k);
                        if(!plan(ps.getJSONObject(id))){launch("login",id);return;}
                        d.put("active",id);d.remove("model");Vault.save(d);Relay.available=new String[0];launch("models",null);
                    }
                }catch(Exception e){toast("无法更新账号。");}
            }).setNegativeButton("取消",null).show();
        }catch(Exception e){toast("无法读取本机账号。");}
    }
    void clearWechat(){
        new AlertDialog.Builder(this).setTitle("清除本机微信连接？")
          .setMessage("本机将删除机器人凭证、配对信息与消息进度。微信端的绑定请在微信中管理。")
          .setNegativeButton("取消",null).setPositiveButton("清除",(v,k)->{
              try{if(Relay.running)return;JSONObject d=Vault.getAll(this);
                  for(String key:new String[]{"wx","owner","cursor","seen","paired"})d.remove(key);
                  Vault.save(d);Relay.message("本机微信连接已清除。",false);
              }catch(Exception e){toast("请稍后重试。");}
          }).show();
    }
    void verify(){
        EditText input=new EditText(this);input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(10)});
        new AlertDialog.Builder(this).setTitle("仅输入 ClawBot 配对数字").setMessage("请勿填写短信验证码或其他账号的验证码。")
          .setView(input).setNegativeButton("取消",null).setPositiveButton("向微信确认",(x,k)->{
             String s=input.getText().toString();input.setText("");
             if(Relay.needPin&&s.matches("[0-9]{1,10}"))Relay.pin=s;
          }).show();
    }
    void saveQR(){
        final Bitmap code=Relay.qr;if(code==null)return;
        new AlertDialog.Builder(this).setTitle("临时保存登录码？")
          .setMessage("仅供你在同一台手机用微信「扫一扫」识别。相册和云备份可能保留副本。请勿转发，使用后检查并删除副本。")
          .setNegativeButton("取消",null).setPositiveButton("临时保存",(dialog,k)->{
            synchronized(Relay.class){
                if(Relay.qr!=code||Relay.temporaryQR!=null)return;
                try{
                    ContentValues meta=new ContentValues();
                    meta.put(MediaStore.Images.Media.DISPLAY_NAME,"QingBridge-"+System.currentTimeMillis()+".png");
                    meta.put(MediaStore.Images.Media.MIME_TYPE,"image/png");meta.put(MediaStore.Images.Media.IS_PENDING,1);
                    Uri link=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,meta);
                    if(link==null)throw new IOException();
                    Relay.temporaryQR=link;
                    try(OutputStream stream=getContentResolver().openOutputStream(link)){
                        if(!code.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IOException();
                    }
                    meta.clear();meta.put(MediaStore.Images.Media.IS_PENDING,0);getContentResolver().update(link,meta,null,null);
                    Relay.changed();toast("已临时保存，请打开微信扫一扫。");
                }catch(Exception e){Relay.deletePicture(this);toast("相册保存失败，请用另一台设备扫码。");}
            }
          }).show();
    }
}
