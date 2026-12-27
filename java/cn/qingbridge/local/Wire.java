package cn.qingbridge.local;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import java.math.BigInteger;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Data-plane code. No webviews, cookies, external proxies or access to other apps. */
final class Wire {
    static final String WX = "https://ilinkai.weixin.qq.com", AUTH = "https://auth.openai.com", API = "https://api.openai.com/v1";
    static final SecureRandom RNG = new SecureRandom();
    static class Problem extends Exception {
        final int status;
        Problem(String s) { this(s,0); }
        Problem(String s,int code) { super(s);status=code; }
    }
    static byte[] bytes(String s) {return s.getBytes(StandardCharsets.UTF_8);}
    static String u8(byte[] b){return new String(b,StandardCharsets.UTF_8);}
    static String b64(byte[] x){return Base64.getUrlEncoder().withoutPadding().encodeToString(x);}
    static byte[] un64(String s){return Base64.getUrlDecoder().decode(s);}
    static String random(){byte[] t=new byte[32]; RNG.nextBytes(t); return b64(t);}
    static String digest(String s) throws Exception {return b64(MessageDigest.getInstance("SHA-256").digest(bytes(s)));}
    static String enc(String s) throws Exception {return URLEncoder.encode(s,"UTF-8");}
    static String form(String... pairs) throws Exception {
        StringBuilder b=new StringBuilder();
        for(int i=0;i<pairs.length;i+=2){
            if(i>0)b.append('&');
            b.append(enc(pairs[i])).append('=').append(enc(pairs[i+1]));
        }
        return b.toString();
    }
    static JSONObject obj(Object... kv) throws JSONException {
        JSONObject o=new JSONObject();
        for(int i=0;i<kv.length;i+=2)o.put((String)kv[i],kv[i+1]);
        return o;
    }
    static String str(JSONObject o,String k){
        if(o==null||o.isNull(k))return "";
        return o.optString(k,"");
    }
    static boolean eq(String a,String b){return a!=null&&b!=null&&MessageDigest.isEqual(bytes(a),bytes(b));}
    static boolean plan(JSONObject p){
        return Arrays.asList(str(p,"scope").split("\\s+")).contains("chatgpt.tokens.use.direct") && !str(p,"access_token").isEmpty();
    }
    static boolean allowedWxHost(String h){
        return h!=null&&h.matches("ilink[a-zA-Z0-9-]*(\\.[a-zA-Z0-9-]+)*\\.weixin\\.qq\\.com");
    }
    static String wxBase(String url) throws Exception {
        if(url.isEmpty())return WX;
        URI u=new URI(url);
        if(!"https".equals(u.getScheme()) || u.getUserInfo()!=null || u.getPort()!=-1 || !allowedWxHost(u.getHost()))
            throw new Problem("微信返回的服务地址未通过检查，已停止。");
        return "https://"+u.getHost();
    }
    static String read(InputStream is,int cap)throws Exception{
        if(is==null)return "";
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        byte[] buf=new byte[8192];int n;
        while((n=is.read(buf))!=-1){
            if(b.size()+n>cap)throw new Problem("服务返回内容过大，已停止。");
            b.write(buf,0,n);
        }
        return u8(b.toByteArray());
    }
    static Problem error(String source,int code,JSONObject data){
        JSONObject e=data.optJSONObject("error");
        String key=e==null?str(data,"error"):str(e,"code");
        if(key.contains("usage_limit")||code==429)return new Problem(source+" 已达到额度或频率上限，请稍后再试或查看用量。",429);
        if(key.equals("invalid_grant")||key.startsWith("refresh_token_")||key.equals("invalid_refresh_token")||code==401)return new Problem(source+" 授权已失效，请重新连接。",401);
        if(code==403||key.equals("subscription_sharing_user_not_eligible"))return new Problem(source+" 拒绝访问（403）。请核对账号权限、所在地区及网络是否支持。",403);
        if(key.equals("subscription_sharing_usage_unavailable"))return new Problem("暂时查不到套餐额度，请稍后再试。",503);
        return new Problem(source+" 未完成请求"+(code>0?"（HTTP "+code+"）":"")+"。",code);
    }
    static String network(String url,String body,String token,boolean isForm,boolean stream) throws Exception {
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        URL target=new URL(url);
        boolean wx=allowedWxHost(target.getHost());
        String src=wx?"微信":"ChatGPT";
        if(!"https".equals(target.getProtocol())||target.getPort()!=-1||target.getUserInfo()!=null||
                !(wx||url.startsWith(API+"/")||url.startsWith(AUTH+"/")))throw new Problem("服务地址不受支持。");
        HttpsURLConnection c=(HttpsURLConnection)target.openConnection();
        try{
            c.setInstanceFollowRedirects(false); c.setUseCaches(false);
            c.setConnectTimeout(15000); c.setReadTimeout(stream?115000:43500);
            c.setRequestProperty("Accept",stream?"text/event-stream":"application/json");
            c.setRequestProperty("User-Agent","QingBridge/1.0 Android");
            if(token!=null&&!token.isEmpty())c.setRequestProperty("Authorization","Bearer "+token);
            if(wx){
                c.setRequestProperty("AuthorizationType","ilink_bot_token");
                c.setRequestProperty("X-WECHAT-UIN",Base64.getEncoder().encodeToString(bytes(Long.toString(RNG.nextInt() & 0xffffffffL))));
            }
            if(body!=null){
                byte[] b=bytes(body);
                c.setRequestMethod("POST");c.setDoOutput(true);
                c.setRequestProperty("Content-Type",isForm?"application/x-www-form-urlencoded":"application/json");
                c.setFixedLengthStreamingMode(b.length);
                try(OutputStream os=c.getOutputStream()){os.write(b);}
            }
            int code=c.getResponseCode();
            if(code<200||code>=300){
                JSONObject j=new JSONObject();
                try(InputStream in=c.getErrorStream()){j=new JSONObject(read(in,81920));}catch(Exception ignored){}
                throw error(src,code,j);
            }
            try(InputStream is=c.getInputStream()){
                if(stream)return collect(is);
                return read(is,3000000);
            }
        } finally{ c.disconnect(); }
    }
    static JSONObject get(String url,String token)throws Exception{
        return new JSONObject(network(url,null,token,false,false));
    }
    static JSONObject wechat(String base,String path,JSONObject body,String token)throws Exception{
        if(!path.startsWith("/ilink/bot/"))throw new Problem("微信接口路径无效。");
        String raw=network(wxBase(base)+path,body==null?null:body.toString(),token,false,false);
        JSONObject o=new JSONObject(raw.isEmpty()?"{}":raw);
        int code=o.optInt("errcode",0);
        if(code==0)code=o.optInt("code",0);
        if(code==0)code=o.optInt("ret",0);
        if(code==-14)throw new Problem("微信登录可能已失效，请稍后重试。若仍失败，请重新扫码。",-14);
        if(code!=0)throw new Problem("微信接口返回错误 "+code+"，请查看微信里的提示。",code);
        return o;
    }
    static String collect(InputStream in)throws Exception{
        BufferedReader r=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8));
        StringBuilder b=new StringBuilder(); String s; int size=0;
        while((s=r.readLine())!=null){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            if((size+=s.length())>4000000)throw new Problem("回答过长，已停止接收。");
            if(!s.startsWith("data:"))continue;
            s=s.substring(5).trim();
            if(s.isEmpty())continue;
            if(s.equals("[DONE]"))break;
            JSONObject v=new JSONObject(s); String type=v.optString("type");
            if("response.output_text.delta".equals(type)||"response.refusal.delta".equals(type))b.append(str(v,"delta"));
            if("response.failed".equals(type)||"error".equals(type)){
                JSONObject resp=v.optJSONObject("response");
                throw error("ChatGPT",0,resp!=null?resp:obj("error",v));
            }
            if("response.incomplete".equals(type))break;
            if("response.completed".equals(type)){
                if(b.length()==0){
                    JSONObject response=v.optJSONObject("response");
                    JSONArray out=response!=null?response.optJSONArray("output"):null;
                    for(int i=0;out!=null&&i<out.length();i++){
                        JSONObject item=out.getJSONObject(i);
                        if(!"message".equals(str(item,"type")))continue;
                        JSONArray content=item.optJSONArray("content");
                        for(int j=0;content!=null&&j<content.length();j++){
                            JSONObject piece=content.getJSONObject(j);
                            if("output_text".equals(str(piece,"type")))b.append(str(piece,"text"));
                        }
                    }
                }
                if(b.toString().trim().isEmpty())throw new Problem("未获得文字回答。");
                return b.toString().trim();
            }
        }
        throw new Problem("回答中断，未发送不完整的内容。");
    }
    static ArrayList<String> models(JSONObject listing)throws Exception{
        ArrayList<String> out=new ArrayList<>();
        JSONArray list=listing.optJSONArray("models");
        for(int i=0;list!=null&&i<list.length();i++){
            JSONObject o=list.getJSONObject(i);String id=str(o,"slug");
            if("list".equals(str(o,"visibility"))&&id.startsWith("gpt-")&&!out.contains(id))out.add(id);
        }
        if(out.isEmpty())throw new Problem("当前账号没有返回可用的 GPT 模型。请检查套餐授权。");
        return out;
    }
    static JSONObject makeInput(String model,JSONArray past,String text)throws Exception{
        JSONArray input=new JSONArray();
        for(int i=Math.max(0,past.length()-8);i<past.length();i++)input.put(past.get(i));
        input.put(obj("role","user","content",text));
        return obj("model",model,"input",input,"store",false,"stream",true,"instructions",
            "你是通过青桥在微信中回复用户的文字助手。只根据当前提供的对话回答。默认用中文，清楚、直接，适合在手机阅读。回答尽量控制在 500 字内。你没有工具，不能访问其他聊天、联系人、文件、设备或执行操作。避免索取密码、验证码、令牌或隐私信息。用户可能是未成年人，请使用适龄内容。");
    }
    static JSONObject baseInfo()throws Exception{return obj("channel_version","2.4.10","bot_agent","QingBridge");}
    static String userText(JSONObject msg){
        if(msg==null||msg.optInt("message_type")!=1||!str(msg,"group_id").isEmpty()||
            str(msg,"from_user_id").isEmpty())return "";
        JSONArray parts=msg.optJSONArray("item_list");
        StringBuilder b=new StringBuilder();
        for(int i=0;parts!=null&&i<parts.length();i++){
            JSONObject p=parts.optJSONObject(i); if(p==null||p.optInt("type")!=1)continue;
            String s=str(p.optJSONObject("text_item"),"text").trim();
            if(!s.isEmpty()){ if(b.length()>0)b.append('\n');b.append(s); }
        }
        return b.toString();
    }
    static boolean authorized(JSONObject msg,String owner){
        return owner!=null&&!owner.isEmpty()&&owner.equals(str(msg,"from_user_id"))
            &&!userText(msg).isEmpty()&&!str(msg,"context_token").isEmpty();
    }
    static boolean pairing(JSONObject msg,String scanner,String challenge){
        return !challenge.isEmpty()&&(scanner.isEmpty()||scanner.equals(str(msg,"from_user_id")))
          &&eq(userText(msg),challenge)&&!str(msg,"context_token").isEmpty();
    }
    static String keyFor(JSONObject m)throws Exception{
        String sender=str(m,"from_user_id");
        String id=str(m,"message_id");
        if(!id.isEmpty()&&!"0".equals(id)&&id.matches("[a-zA-Z0-9:_-]+"))return digest(sender+"#"+id);
        return digest(sender+"#"+str(m,"seq")+"#"+m.optLong("create_time_ms",0)+"#"+userText(m)+"#"+str(m,"context_token"));
    }
    static String accept(JSONObject msg,String owner,long since,Set<String> ledger,JSONArray seen)throws Exception{
        if(!authorized(msg,owner))return "";
        String t=userText(msg);
        if(t.matches("[0-9]{6}"))return "";
        long at=msg.optLong("create_time_ms",0);
        if(at>0&&at<since)return "";
        String key=keyFor(msg);
        if(!ledger.add(key))return "";
        seen.put(key);
        while(seen.length()>192)ledger.remove(seen.remove(0).toString());
        return key;
    }
    static String clip(String s,int n){return s.codePointCount(0,s.length())<=n?s:s.substring(0,s.offsetByCodePoints(0,n-1))+"…";}
    static JSONObject outgoing(String uid,String ctx,String id,String text)throws Exception{
        if(uid.isEmpty()||ctx.isEmpty()||text.trim().isEmpty())throw new Problem("缺少微信回复所需的信息。");
        return obj("msg",obj("from_user_id","","to_user_id",uid,"client_id",id,"message_type",2,
                "message_state",2,"context_token",ctx,
                "item_list",new JSONArray().put(obj("type",1,"text_item",obj("text",clip(text,1500))))),
            "base_info",baseInfo());
    }
}
