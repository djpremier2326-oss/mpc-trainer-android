package com.bytbeat.dayplan;

import android.content.Context;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Independent encrypted originals. Only recover a requested card, never roll back the planner. */
final class FavoriteFiles {
    private final DataVault vault;
    private final File originals, scratch;
    FavoriteFiles(Context context,DataVault vault){
        this.vault=vault;
        originals=new File(context.getFilesDir(),"favorite-originals");
        scratch=new File(context.getCacheDir(),"favorite-transfers");
        originals.mkdirs();scratch.mkdirs();
        File[] files=scratch.listFiles();
        if(files!=null)for(File f:files)if(f.lastModified()<System.currentTimeMillis()-3600000L)f.delete();
    }
    private File path(File dir,String key){
        if(key==null||!key.matches("[a-z0-9-]{1,100}"))throw new IllegalArgumentException();
        return new File(dir,key);
    }
    boolean append(String token,int offset,String data){
        try{
            if(data.length()>262144||offset<0)return false;
            File f=path(scratch,token);
            if(offset==0&&!f.createNewFile())return false;
            byte[] bytes=Base64.decode(data,Base64.NO_WRAP);
            if(f.length()!=offset||offset+bytes.length>100000000)return false;
            try(FileOutputStream out=new FileOutputStream(f,true)){out.write(bytes);}
            return true;
        }catch(Exception e){return false;}
    }
    void save(String token,String id,String mime,int size)throws Exception{
        File src=path(scratch,token),target=path(originals,id);
        File temp=File.createTempFile("save-", ".tmp",originals);
        try{
            if(size<1||src.length()!=size||!mime.matches("(image|video)/[a-zA-Z0-9.+-]{1,60}"))throw new IOException();
            ByteArrayOutputStream header=new ByteArrayOutputStream();
            new DataOutputStream(header).writeUTF(mime);
            try(InputStream in=new SequenceInputStream(new ByteArrayInputStream(header.toByteArray()),new FileInputStream(src));
                FileOutputStream out=new FileOutputStream(temp)){
                vault.crypto.seal(in,out,false);out.getFD().sync();
            }
            if(!temp.renameTo(target))throw new IOException();
        }finally{temp.delete();src.delete();}
    }
    private final Map<String,Set<String>> archiveIds=new HashMap<>();
    String recover(String token,String id,int cursor)throws Exception{
        File output=path(scratch,token),original=path(originals,id);
        if(cursor==0&&original.isFile()){
            try(InputStream in=new FileInputStream(original)){
                try(OutputStream out=new FileOutputStream(output)){vault.crypto.open(in,out,null);}
                try(RandomAccessFile f=new RandomAccessFile(output,"r")){
                    String mime=f.readUTF();
                    return descriptor(output,mime,f.getFilePointer(),1);
                }
            }catch(Exception damaged){output.delete();}
        }
        // Older versions kept originals only in complete vault archives.
        File[] archives=vault.snapshots();
        for(int index=Math.max(0,cursor-1);index<archives.length;index++){
            File snapshot=archives[index];
            Set<String> known=archiveIds.get(snapshot.getName());
            if(known!=null&&!known.contains(id))continue;
            File zip=File.createTempFile("recover-", ".zip",scratch);
            try{
                try(InputStream in=new FileInputStream(snapshot);OutputStream out=new FileOutputStream(zip)){
                    vault.crypto.open(in,out,null);
                }
                try(ZipFile archive=new ZipFile(zip);InputStream in=archive.getInputStream(archive.getEntry("manifest.json"))){
                    ByteArrayOutputStream text=new ByteArrayOutputStream();DataVault.copy(in,text);
                    JSONArray rows=new JSONObject(text.toString("UTF-8")).getJSONArray("wishes");
                    Set<String> ids=new HashSet<>();
                    for(int i=0;i<rows.length();i++)ids.add(rows.getJSONObject(i).getString("id"));
                    if(archiveIds.size()>24)archiveIds.clear();
                    archiveIds.put(snapshot.getName(),ids);
                    for(int i=0;i<rows.length();i++){
                        JSONObject row=rows.getJSONObject(i);
                        if(!id.equals(row.getString("id")))continue;
                        String mime;
                        try(OutputStream out=new FileOutputStream(output)){
                            if(row.has("file")){
                                String name=row.getString("file");
                                if(!name.matches("blobs/[0-9]+[.]bin"))throw new IOException();
                                ZipEntry entry=archive.getEntry(name);
                                if(entry.getSize()!=row.getLong("bytes")||entry.getSize()>100000000)throw new IOException();
                                try(InputStream bytes=archive.getInputStream(entry)){DataVault.copy(bytes,out);}
                                mime=row.getString("mime");
                            }else{
                                String uri=row.getString("value");int split=uri.indexOf(";base64,");
                                if(!uri.startsWith("data:")||split<6)throw new IOException();
                                mime=uri.substring(5,split);out.write(Base64.decode(uri.substring(split+8),Base64.DEFAULT));
                            }
                        }
                        return descriptor(output,mime,0,index+2);
                    }
                }
            }catch(Exception unreadable){output.delete();}finally{zip.delete();}
        }
        return "";
    }
    private String descriptor(File file,String mime,long start,int next)throws Exception{
        long size=file.length()-start;
        if(size<1||size>100000000||!mime.matches("(image|video)/[a-zA-Z0-9.+-]{1,60}"))throw new IOException();
        return new JSONObject().put("mime",mime).put("start",start).put("size",size).put("next",next).toString();
    }
    String read(String token,int offset,int size){
        try(RandomAccessFile f=new RandomAccessFile(path(scratch,token),"r")){
            if(size<1||size>196608)return "";
            f.seek(offset);byte[] bytes=new byte[size];f.readFully(bytes);
            return Base64.encodeToString(bytes,Base64.NO_WRAP);
        }catch(Exception e){return "";}
    }
    void clear(String token){path(scratch,token).delete();}
    void remove(String id){path(originals,id).delete();}
}
