package cn.qingbridge.local;

import android.content.*;
import android.security.keystore.*;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;
import static cn.qingbridge.local.Wire.*;

final class Vault {
    private static final String KEY="qingbridge.state.v1";
    private static JSONObject data;
    private static SecretKey key;
    private static SharedPreferences settings;
    private static void init(Context context)throws Exception{
        if(data!=null)return;
        settings=context.getApplicationContext().getSharedPreferences("qingbridge",Context.MODE_PRIVATE);
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if(!keys.containsAlias(KEY)){
            KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            gen.generateKey();
        }
        key=(SecretKey)keys.getKey(KEY,null);
        String old=settings.getString("data","");
        if(old.isEmpty()){
            save(obj("host","urn:uuid:"+UUID.randomUUID().toString(),"profiles",new JSONObject()));
        }else{
            String[] parts=old.split("\\.");
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,un64(parts[0])));
            data=new JSONObject(u8(cipher.doFinal(un64(parts[1]))));
        }
    }
    static synchronized JSONObject getAll(Context c)throws Exception{
        init(c); return new JSONObject(data.toString());
    }
    static synchronized void save(JSONObject root)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key);
        String raw=root.toString();
        String encrypted=b64(cipher.getIV())+"."+b64(cipher.doFinal(bytes(raw)));
        if(!settings.edit().putString("data",encrypted).commit())throw new Problem("未能安全保存设置，已暂停。");
        data=new JSONObject(raw);
    }
    static JSONObject profile(JSONObject root){
        JSONObject p=root.optJSONObject("profiles");
        return p==null?null:p.optJSONObject(str(root,"active"));
    }
    static JSONObject withoutTokens(JSONObject p)throws Exception{
        return obj("email",str(p,"email"),"sub",str(p,"sub"),"client_id",str(p,"client_id"));
    }
}
