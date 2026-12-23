package com.example.elderly.care;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.HexFormat;
import static com.example.elderly.care.CareAccess.*;

/** Reserve inside the business transaction. Duplicates wait for the first commit. */
record CareRequests(CareAccess access, long user, String key, String operation) {
    String begin(Object body) {
        if(key==null)return null;
        check(key.matches("[a-zA-Z0-9_-]{8,64}"),"请求编号无效");
        String hash;
        try { hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.toString().getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException e){ throw new IllegalStateException(e); }
        access.db.update("INSERT INTO care_request(actor_id,request_id,operation,payload_hash) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE actor_id=actor_id",user,key,operation,hash);
        var row=access.one("SELECT * FROM care_request WHERE actor_id=? AND request_id=? FOR UPDATE",user,key);
        state(operation.equals(row.get("operation")) && hash.equals(row.get("payload_hash")));
        return (String)row.get("result");
    }
    void finish(Object result){
        if(key!=null)access.db.update("UPDATE care_request SET result=? WHERE actor_id=? AND request_id=?",result.toString(),user,key);
    }
}
