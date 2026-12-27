package com.bytbeat.dayplan;

import android.content.Context;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** A read-only view over a single authenticated local snapshot, independent of full restore. */
final class AlbumRecovery {
    private final DataVault vault;
    private final File cache;
    private ZipFile archive;
    private final Set<String> entries=new HashSet<>();
    private String session;
    private InputStream stream;
    private String current;
    private long offset;
    private CRC32 crc;
    AlbumRecovery(Context context,DataVault vault){
        this.vault=vault;
        cache=new File(context.getCacheDir(),"album-recovery");cache.mkdirs();
        File[] stale=cache.listFiles();
        if(stale!=null)for(File file:stale)if(file.lastModified()<System.currentTimeMillis()-3600000L)file.delete();
    }
    private void endStream(){
        if(stream!=null)try{stream.close();}catch(IOException ignored){}
        stream=null;current=null;
    }
    synchronized void close(String token){
        if(token!=null&&!token.equals(session))return;
        endStream();entries.clear();session=null;
        if(archive!=null)try{archive.close();}catch(IOException ignored){}
        archive=null;
    }
    synchronized String open(String token,int index)throws Exception{
        close(null);
        File[] files=vault.snapshots();
        if(index<0||index>=files.length)return "{\"end\":true}";
        File temp=File.createTempFile("photo-", ".zip",cache);
        try{
            try(InputStream in=new FileInputStream(files[index]);OutputStream out=new FileOutputStream(temp)){
                vault.crypto.open(in,out,null);
            }
            archive=new ZipFile(temp,ZipFile.OPEN_READ|ZipFile.OPEN_DELETE);
            ZipEntry manifest=archive.getEntry("manifest.json");
            if(manifest==null||manifest.getSize()>50000000)throw new IOException();
            JSONObject data;
            try(InputStream in=archive.getInputStream(manifest)){
                ByteArrayOutputStream text=new ByteArrayOutputStream();DataVault.copy(in,text);
                data=new JSONObject(text.toString("UTF-8"));
            }
            if(!"black-deeds-vault-1".equals(data.optString("format")))throw new IOException();
            JSONArray rows=data.getJSONArray("media");
            JSONArray folders=data.getJSONObject("state").optJSONArray("mediaFolders");
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                String name=row.getString("file");
                if(!name.matches("blobs/[0-9]+[.]bin"))throw new IOException();
                ZipEntry entry=archive.getEntry(name);
                if(entry==null||entry.getSize()!=row.getLong("bytes"))throw new IOException();
                entries.add(name);
            }
            session=token;
            return new JSONObject().put("rows",rows).put("folders",folders)
                .put("time",data.optLong("createdAt",files[index].lastModified()))
                .put("more",index+1<files.length).toString();
        }catch(Exception e){close(null);throw e;}finally{temp.delete();}
    }
    synchronized String read(String token,String name,long at,int length){
        if(!token.equals(session)||!entries.contains(name)||length<1||length>196608)return "!";
        try{
            ZipEntry entry=archive.getEntry(name);
            if(at==0){
                endStream();stream=archive.getInputStream(entry);current=name;offset=0;crc=new CRC32();
            }
            if(!name.equals(current)||at!=offset||at+length>entry.getSize())throw new IOException();
            byte[] data=new byte[length];new DataInputStream(stream).readFully(data);crc.update(data);offset+=length;
            if(offset==entry.getSize()){
                endStream();
                if(crc.getValue()!=entry.getCrc())throw new IOException();
            }
            return Base64.encodeToString(data,Base64.NO_WRAP);
        }catch(Exception e){endStream();return "!";}
    }
}
