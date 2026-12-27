package cn.qingbridge.local;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;
import static cn.qingbridge.local.Wire.*;

/** Desktop JVM tests. HTTPS calls are intercepted in memory, without outside traffic. */
public class LocalTest {
    static int passed=0;
    static void ok(boolean value){if(!value)throw new AssertionError("Failed at "+(passed+1));passed++;}
    interface Action{void run()throws Exception;}
    static void rejects(Action a)throws Exception{try{a.run();}catch(Problem e){passed++;return;}throw new AssertionError("Expected rejection");}
    static Map<String,String> decode(String form)throws Exception{
        Map<String,String> r=new HashMap<>();for(String s:form.split("&")){
            String[] kv=s.split("=",2);r.put(kv[0],URLDecoder.decode(kv[1],"UTF-8"));
        }return r;
    }
    static KeyPair pair;static JSONObject keys;
    static String signed(String nonce)throws Exception{
        String start=b64(bytes(obj("alg","RS256","kid","local").toString()))+"."
            +b64(bytes(obj("iss",AUTH,"aud","local-id","nonce",nonce,"sub","test-person","exp",Login.now()+900).toString()));
        Signature sig=Signature.getInstance("SHA256withRSA");sig.initSign(pair.getPrivate());sig.update(bytes(start));
        return start+"."+b64(sig.sign());
    }
    static String challenge,redirect,nonce,issued,posted,remote;
    static int tokens;
    static class Transport extends HttpsURLConnection {
        ByteArrayOutputStream os=new ByteArrayOutputStream();
        Transport(URL u){super(u);}
        public String getCipherSuite(){return "";}
        public java.security.cert.Certificate[] getLocalCertificates(){return null;}
        public java.security.cert.Certificate[] getServerCertificates(){return null;}
        public void disconnect(){}
        public void connect(){}
        public boolean usingProxy(){return false;}
        public OutputStream getOutputStream(){return os;}
        public int getResponseCode(){return 200;}
        public InputStream getInputStream(){
            try{
                String out;String data=u8(os.toByteArray());String path=url.toString();
                if(path.equals(Login.TOKEN)){
                    Map<String,String> f=decode(data);
                    ok(issued.equals(f.get("client_id")));ok(f.get("resource").equals(API));
                    if(tokens==0){
                        ok(f.get("code").equals("example"));ok(redirect.equals(f.get("redirect_uri")));
                        ok(digest(f.get("code_verifier")).equals(challenge));
                    }else ok(f.get("refresh_token").equals("test-renew-1"));
                    tokens++;
                    out=obj("scope",Login.SCOPE,"access_token","test-"+tokens,"refresh_token","test-renew-"+tokens,
                        "id_token",signed(nonce),"token_type","Bearer","expires_in",3600).toString();
                }else if(path.equals(AUTH+"/.well-known/jwks.json"))out=keys.toString();
                else if(path.equals(API+"/models"))out="{\"models\":[{\"visibility\":\"hidden\",\"slug\":\"gpt-hidden\"},{\"visibility\":\"list\",\"slug\":\"gpt-example\"}]}";
                else if(path.equals(API+"/responses")){
                    ok("Bearer test-2".equals(getRequestProperty("Authorization")));remote=data;
                    out="data: {\"type\":\"response.output_text.delta\",\"delta\":\"你好\"}\n\ndata: {\"type\":\"response.completed\"}\n\n";
                }else if(path.equals(WX+"/ilink/bot/sendmessage")){
                    ok("Bearer dummy-wx".equals(getRequestProperty("Authorization")));posted=data;out="{\"ret\":0}";
                }else if(path.equals(WX+"/ilink/bot/getupdates")){
                    out=obj("ret",0,"msgs",new JSONArray().put(input("other","private","a")).put(input("own","hi","b")).put(input("own","hi","b"))).toString();
                }else throw new AssertionError("Unexpected network activity");
                return new ByteArrayInputStream(bytes(out));
            }catch(Exception e){throw new AssertionError(e);}
        }
    }
    static JSONObject input(String id,String text,String mid)throws Exception{
        return obj("from_user_id",id,"message_id",mid,"message_type",1,"context_token","ctx","create_time_ms",100,
            "item_list",new JSONArray().put(obj("type",1,"text_item",obj("text",text))));
    }
    public static void main(String[] args)throws Exception{
        URL.setURLStreamHandlerFactory(protocol->"https".equals(protocol)?new URLStreamHandler(){
            protected URLConnection openConnection(URL u){return new Transport(u);}
        }:null);
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);pair=gen.generateKeyPair();
        RSAPublicKey pub=(RSAPublicKey)pair.getPublic();
        keys=obj("keys",new JSONArray().put(obj("kty","RSA","kid","local","n",b64(pub.getModulus().toByteArray()),"e",b64(pub.getPublicExponent().toByteArray()))));
        String host="urn:uuid:"+UUID.randomUUID();
        JSONObject p=Login.signIn(null,host,new Login.Events(){
            public void open(String uri)throws Exception{
                URI u=new URI(uri);Map<String,String> query=decode(u.getRawQuery());
                ok(query.get("client_id").equals(Login.DYNAMIC));ok(query.get("ext_agent_host_id").equals(host));
                ok(query.get("code_challenge_method").equals("S256"));
                nonce=query.get("nonce");redirect=query.get("redirect_uri");challenge=query.get("code_challenge");
                URI cb=new URI(redirect);ok(cb.getHost().equals("127.0.0.1")&&cb.getPath().equals("/auth/callback"));
                try(Socket socket=new Socket(cb.getHost(),cb.getPort())){
                    socket.getOutputStream().write(bytes("GET /auth/callback?state="+query.get("state")+"&code=example&client_id=local-id HTTP/1.1\r\nHost: "+cb.getAuthority()+"\r\n\r\n"));
                    socket.getOutputStream().flush();
                }
            }
            public void issued(String id){issued=id;}
            public void check(){}
        });
        ok(plan(p));ok(!plan(obj("scope","openid","access_token","a")));ok(str(p,"sub").equals("test-person"));
        rejects(()->Login.verify(signed("different"),keys,"local-id",nonce,""));
        rejects(()->Login.verify(signed(nonce),keys,"second-id",nonce,""));
        rejects(()->Login.verify(signed(nonce),keys,"local-id",nonce,"wrong-user"));
        ok(Login.callback("/auth/callback?state=wrong&code=fake&client_id=x","s","")==null);
        rejects(()->Login.callback("/auth/callback?state=s&code=fake&client_id=new-id","s","local-id"));
        rejects(()->Login.callback("/auth/callback?state=s&error=access_denied","s",""));
        p.put("until",0);JSONObject updated=Login.refresh(p);
        ok(str(updated,"refresh_token").equals("test-renew-2"));
        String access=updated.getString("access_token");List<String> choices=models(get(API+"/models",access));ok(choices.size()==1);
        ok(pairing(input("own","123456","t"),"own","123456"));
        ok(!pairing(input("other","123456","t"),"own","123456"));
        ok(!pairing(input("own","654321","t"),"own","123456"));
        ok(!authorized(input("own","hello","f").put("group_id","group"),"own"));
        ok(!authorized(input("own","hello","f").put("message_type",2),"own"));
        Set<String> seen=new HashSet<>();JSONArray recent=new JSONArray();
        ok(accept(input("own","123456","code"),"own",0,seen,recent).isEmpty());
        ok(accept(input("own","hello","stale"),"own",101,seen,recent).isEmpty());
        JSONArray msgs=wechat(WX,"/ilink/bot/getupdates",obj("get_updates_buf",""),"dummy-wx").getJSONArray("msgs");
        int answered=0;
        for(int i=0;i<msgs.length();i++){
            JSONObject m=msgs.getJSONObject(i);
            String key=accept(m,"own",0,seen,recent);
            if(key.isEmpty())continue;
            JSONObject request=makeInput(choices.get(0),new JSONArray(),userText(m));
            ok(request.getBoolean("stream")&&!request.getBoolean("store"));
            String reply=network(API+"/responses",request.toString(),access,false,true);
            ok(reply.equals("你好"));
            wechat(WX,"/ilink/bot/sendmessage",outgoing("own","ctx","id-"+key,reply),"dummy-wx");answered++;
        }
        ok(answered==1&&recent.length()==1);ok(!remote.contains("private")&&!remote.contains("ctx")&&!remote.contains("dummy-wx"));
        ok(posted.contains("你好")&&posted.contains("\"to_user_id\":\"own\"")&&!posted.contains(access));
        rejects(()->collect(new ByteArrayInputStream(bytes("data: {\"type\":\"response.output_text.delta\",\"delta\":\"half\"}\n\n"))));
        rejects(()->collect(new ByteArrayInputStream(bytes("data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"subscription_sharing_usage_limit_exceeded\"}}}\n\n"))));
        rejects(()->wxBase("https://example.org/"));
        rejects(()->wxBase("http://ilinkai.weixin.qq.com/"));
        ok(wxBase("https://ilinkai.weixin.qq.com/").equals(WX));
        for(int i=0;i<222;i++)accept(input("own","msg",Integer.toString(i)),"own",0,seen,recent);
        ok(seen.size()==192&&recent.length()==192);
        ok(clip("你好🌍xyz",4).equals("你好🌍…"));
        System.out.println("PASS: "+passed+" checks. HTTPS mocked. Real loopback, no accounts or messages used.");
    }
}
