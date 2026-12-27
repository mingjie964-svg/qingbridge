package cn.qingbridge.local;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.util.*;
import java.math.BigInteger;
import org.json.*;
import static cn.qingbridge.local.Wire.*;

/** Native public client. Official Sign in with ChatGPT, loopback + PKCE. */
final class Login {
    static final String DYNAMIC="dynamic_agent_client";
    static final String TOKEN=AUTH+"/api/accounts/oauth/token";
    static final String SCOPE="openid profile email offline_access resource.invoke chatgpt.tokens.use.direct";
    interface Events {
        void open(String url)throws Exception;
        void issued(String id)throws Exception;
        void check()throws Exception;
    }
    static long now(){return System.currentTimeMillis()/1000;}
    static String authURL(JSONObject prev,String host,String redirect,String state,String nonce,String verifier)throws Exception{
        String client=str(prev,"client_id"); boolean first=client.isEmpty();
        String url=AUTH+"/api/accounts/authorize?"+form("client_id",first?DYNAMIC:client,"ext_agent_host_id",host,
            "response_type","code","redirect_uri",redirect,"scope",SCOPE,"resource",API,"state",state,
            "nonce",nonce,"code_challenge_method","S256","code_challenge",digest(verifier));
        if(first)url+="&"+form("agent_name_hint","青桥");
        if(!first&&!str(prev,"id_token").isEmpty())url+="&"+form("id_token_hint",str(prev,"id_token"));
        if(!first&&!str(prev,"access_token").isEmpty()&&!plan(prev))url+="&prompt=consent";
        return url;
    }
    static HashMap<String,String> callback(String path,String state,String prev)throws Exception{
        if(!path.startsWith("/auth/callback?"))return null;
        HashMap<String,String> vals=new HashMap<>();
        for(String pair:path.substring(path.indexOf('?')+1).split("&")){
            String[] kv=pair.split("=",2); if(kv.length!=2)continue;
            String k=URLDecoder.decode(kv[0],"UTF-8");
            if(vals.containsKey(k))return null;
            vals.put(k,URLDecoder.decode(kv[1],"UTF-8"));
        }
        if(!eq(state,vals.get("state")))return null;
        if(vals.containsKey("iss")&&!AUTH.equals(vals.get("iss")))throw new Problem("授权来源校验失败。");
        if(vals.containsKey("error"))throw new Problem("ChatGPT 授权未完成，已取消本次连接。");
        String id=vals.containsKey("client_id")?vals.get("client_id"):prev;
        if(id.isEmpty()||DYNAMIC.equals(id)||!id.matches("[A-Za-z0-9._:-]{2,256}")||(!prev.isEmpty()&&!id.equals(prev))||
           vals.get("code")==null||vals.get("code").isEmpty())throw new Problem("ChatGPT 返回的授权信息不完整或不匹配。");
        vals.put("client_id",id);return vals;
    }
    static String line(InputStream stream)throws Exception{
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        for(int i=0;i<16384;i++){
            int b=stream.read();
            if(b<0||b=='\n')return u8(buf.toByteArray());
            if(b!='\r')buf.write(b);
        }
        throw new IOException();
    }
    static void answer(Socket s,boolean accepted)throws Exception{
        String msg=accepted?"授权结果已经送回青桥。请切回应用查看连接状态。":"此请求无效或已过期。请返回青桥重试。";
        byte[] b=bytes("<!doctype html><html lang=zh-CN><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>青桥</title><body style='padding:11%;color:#073e39;font:18px/1.7 sans-serif;background:#f3f7f6'><h2>青桥</h2>"+msg+"</body></html>");
        OutputStream os=s.getOutputStream();os.write(bytes("HTTP/1.1 "+(accepted?"200 OK":"400 Bad Request")+"\r\nContent-Type: text/html; charset=utf-8\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'\r\nReferrer-Policy: no-referrer\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: "+b.length+"\r\n\r\n"));os.write(b);os.flush();
    }
    static JSONObject signIn(JSONObject prev,String host,Events event)throws Exception{
        String state=random(),nonce=random(),verifier=random();
        HashMap<String,String> cb=null;String redirect;
        try(ServerSocket server=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"))){
            String listener="127.0.0.1:"+server.getLocalPort();redirect="http://"+listener+"/auth/callback";
            server.setSoTimeout(650);
            event.open(authURL(prev,host,redirect,state,nonce,verifier));
            long limit=now()+300;
            while(cb==null&&now()<limit){
                event.check();
                try(Socket s=server.accept()){
                    s.setSoTimeout(1700);
                    if(!s.getInetAddress().isLoopbackAddress())continue;
                    InputStream input=new BufferedInputStream(s.getInputStream());
                    String[] first=line(input).split(" ");
                    boolean ok=false;
                    for(int k=0;k<60;k++){
                        String l=line(input);if(l.isEmpty())break;
                        if(l.toLowerCase(Locale.ROOT).startsWith("host:"))ok=listener.equals(l.substring(5).trim());
                    }
                    if(ok&&first.length==3&&"GET".equals(first[0])){
                        try{cb=callback(first[1],state,str(prev,"client_id"));}
                        catch(Problem p){try{answer(s,false);}catch(Exception ignored){} throw p;}
                    }
                    answer(s,cb!=null);
                }catch(IOException|IllegalArgumentException ignored){}
            }
        }
        if(cb==null)throw new Problem("等待登录超时，请重新打开授权页。");
        event.check();
        String client=cb.get("client_id");
        event.issued(client);
        JSONObject t=new JSONObject(network(TOKEN,form("grant_type","authorization_code","client_id",client,
            "code",cb.get("code"),"code_verifier",verifier,"redirect_uri",redirect,"resource",API),null,true,false));
        JSONObject keys=get(AUTH+"/.well-known/jwks.json",null);
        JSONObject claims=verify(t.getString("id_token"),keys,client,nonce,str(prev,"sub"));
        event.check();
        return profile(t,client,claims);
    }
    static JSONObject verify(String jwt,JSONObject keys,String client,String nonce,String oldSub)throws Exception{
        String[] p=jwt.split("\\.",-1);
        Problem bad=new Problem("ChatGPT 身份校验失败，请核对手机时间后重新登录。");
        if(p.length!=3)throw bad;
        JSONObject header=new JSONObject(u8(un64(p[0])));
        if(!"RS256".equals(str(header,"alg"))||str(header,"kid").isEmpty()||header.has("crit"))throw bad;
        JSONArray a=keys.getJSONArray("keys"); boolean verified=false;
        for(int i=0;i<a.length();i++){
            JSONObject k=a.getJSONObject(i);
            if(!str(header,"kid").equals(str(k,"kid"))||!"RSA".equals(str(k,"kty"))
               ||!"sig".equals(k.optString("use","sig"))||!"RS256".equals(k.optString("alg","RS256")))continue;
            BigInteger n=new BigInteger(1,un64(k.getString("n"))),e=new BigInteger(1,un64(k.getString("e")));
            if(n.bitLength()<2048)throw bad;
            PublicKey key=KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n,e));
            Signature sig=Signature.getInstance("SHA256withRSA");
            sig.initVerify(key);sig.update(bytes(p[0]+"."+p[1]));
            verified=sig.verify(un64(p[2]));if(verified)break;
        }
        if(!verified)throw bad;
        JSONObject c=new JSONObject(u8(un64(p[1])));
        JSONArray aud=c.optJSONArray("aud");
        boolean ok=client.equals(str(c,"aud"));
        if(aud!=null){
            for(int i=0;i<aud.length();i++)if(client.equals(aud.optString(i)))ok=true;
            if(aud.length()>1&&!client.equals(str(c,"azp")))ok=false;
        }
        if(!ok||!AUTH.equals(str(c,"iss"))||c.optLong("exp",0)<=now()||c.optLong("iat",0)>now()+90
            ||c.optLong("nbf",0)>now()+90||(c.has("azp")&&!client.equals(str(c,"azp")))
            ||(nonce!=null&&!eq(nonce,str(c,"nonce")))||str(c,"sub").isEmpty()||
            (!oldSub.isEmpty()&&!oldSub.equals(str(c,"sub"))))throw bad;
        return c;
    }
    static JSONObject profile(JSONObject t,String id,JSONObject claims)throws Exception{
        if(!"Bearer".equalsIgnoreCase(str(t,"token_type"))||str(t,"access_token").isEmpty()||t.optLong("expires_in",0)<=0)
            throw new Problem("未取得有效的 ChatGPT 授权。");
        return obj("client_id",id,"sub",str(claims,"sub"),"email",str(claims,"email"),
            "id_token",str(t,"id_token"),"access_token",str(t,"access_token"),"refresh_token",str(t,"refresh_token"),
            "scope",str(t,"scope"),"until",now()+t.getLong("expires_in"));
    }
    static JSONObject refresh(JSONObject p)throws Exception{
        if(!plan(p))throw new Problem("请先授权使用 ChatGPT 套餐。");
        if(p.optLong("until",0)>now()+100)return p;
        if(str(p,"refresh_token").isEmpty())throw new Problem("请重新登录 ChatGPT。",401);
        String client=p.getString("client_id");
        JSONObject t=new JSONObject(network(TOKEN,form("grant_type","refresh_token","client_id",client,
            "refresh_token",p.getString("refresh_token"),"resource",API),null,true,false));
        if(!t.has("scope"))t.put("scope",str(p,"scope"));
        if(str(t,"refresh_token").isEmpty())throw new Problem("未获得续期授权，请重新登录。",401);
        if(!str(t,"id_token").isEmpty()){
            JSONObject c=verify(t.getString("id_token"),get(AUTH+"/.well-known/jwks.json",null),client,null,p.getString("sub"));
            if(str(c,"email").isEmpty())c.put("email",str(p,"email"));
            return profile(t,client,c);
        }
        t.put("id_token",str(p,"id_token"));
        return profile(t,client,p);
    }
    static boolean revoke(JSONObject p){
        if(str(p,"refresh_token").isEmpty())return str(p,"access_token").isEmpty();
        try{
            String url=get(AUTH+"/.well-known/openid-configuration",null).getString("revocation_endpoint");
            if(!url.startsWith(AUTH+"/"))return false;
            network(url,form("token",p.getString("refresh_token"),"token_type_hint","refresh_token","client_id",p.getString("client_id")),null,true,false);
            return true;
        }catch(Exception ignored){return false;}
    }
}
