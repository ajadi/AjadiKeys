package com.ajadi.keys;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.io.*;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import java.security.MessageDigest;
import java.util.Arrays;
import org.json.*;

final class KeyUpdates {
    static final String API="https://api.github.com/repos/ajadi/AjadiKeys/releases/latest";
    static final String RELEASES="https://github.com/ajadi/AjadiKeys/releases";
    static final int LIMIT=8 * 1024 * 1024;
    private KeyUpdates(){}
    static final class Asset {
        final String version,url,digest;
        final int size;
        Asset(String v,String u,String d,int s){version=v;url=u;digest=d;size=s;}
    }
    static int[] parse(String v){
        if(v==null||!v.matches("(0|[1-9][0-9]{0,5})[.](0|[1-9][0-9]{0,5})[.](0|[1-9][0-9]{0,5})"))
            throw new IllegalArgumentException("Invalid version");
        String[] parts=v.split("[.]");
        return new int[]{Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2])};
    }
    static boolean newer(String latest,String installed){
        int[] a=parse(latest),b=parse(installed);
        for(int i=0;i<a.length;i++)if(a[i]!=b[i])return a[i]>b[i];
        return false;
    }
    static Asset select(JSONObject response,String installed) throws Exception {
        if(response.optBoolean("draft",true)||response.optBoolean("prerelease",true))
            throw new IOException("Not a published stable release");
        String tag=response.getString("tag_name");
        if(!tag.startsWith("v"))throw new IOException("Not a keyboard release");
        String version=tag.substring(1);
        if(!newer(version,installed))return null;
        String name="AjadiKeys-"+version+"-debug.apk",url=RELEASES+"/download/"+tag+"/"+name;
        JSONArray assets=response.getJSONArray("assets");
        for(int i=0;i<assets.length();i++){
            JSONObject a=assets.getJSONObject(i);
            if(!name.equals(a.optString("name")))continue;
            long size=a.optLong("size");
            String digest=a.optString("digest");
            if(!url.equals(a.optString("browser_download_url"))||!"uploaded".equals(a.optString("state"))
                    ||size<1||size>LIMIT||!digest.matches("sha256:[0-9a-f]{64}"))
                throw new IOException("Invalid official APK metadata");
            return new Asset(version,url,digest.substring(7),(int)size);
        }
        throw new IOException("Official APK not found");
    }
    private static HttpsURLConnection connection(URL url) throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)url.openConnection();
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(6000);c.setReadTimeout(6000);
        c.setUseCaches(false);c.setRequestProperty("User-Agent","AjadiKeys-Update");
        return c;
    }
    private static void bounded(InputStream in,OutputStream out,int limit,long deadline,MessageDigest hash) throws IOException {
        byte[] buffer=new byte[8192];int total=0,n;
        while((n=in.read(buffer))>=0){
            if(Thread.currentThread().isInterrupted()||System.nanoTime()>deadline)throw new InterruptedIOException();
            if((total+=n)>limit)throw new IOException("Size limit exceeded");
            if(hash!=null)hash.update(buffer,0,n);
            out.write(buffer,0,n);
        }
    }
    static Asset check(String installed) throws Exception {
        HttpsURLConnection c=connection(new URL(API));
        c.setRequestProperty("Accept","application/vnd.github+json");
        try{
            if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){bounded(in,bytes,256*1024,System.nanoTime()+20_000_000_000L,null);}
            return select(new JSONObject(bytes.toString("UTF-8")),installed);
        }finally{c.disconnect();}
    }
    static boolean allowedRedirect(URL url){
        return "https".equals(url.getProtocol())&&"release-assets.githubusercontent.com".equals(url.getHost())
                &&(url.getPort()==-1||url.getPort()==443)&&url.getUserInfo()==null&&url.getRef()==null;
    }
    static File download(Asset asset,File directory,PackageManager pm,String packageName) throws Exception {
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Cannot create private directory");
        File file=File.createTempFile("update-",".apk",directory);
        boolean keep=false;
        try{
            URL url=new URL(asset.url);long deadline=System.nanoTime()+45_000_000_000L;
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            for(int redirects=0;;redirects++){
                HttpsURLConnection c=connection(url);
                try{
                    int status=c.getResponseCode();
                    if(status==301||status==302||status==303||status==307||status==308){
                        String location=c.getHeaderField("Location");
                        if(redirects>=2||location==null||!allowedRedirect(url=new URL(url,location)))
                            throw new IOException("Unexpected download redirect");
                        continue;
                    }
                    if(status!=200)throw new IOException("HTTP "+status);
                    if(c.getContentLength()>asset.size)throw new IOException("Unexpected length");
                    try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(file)){
                        bounded(in,out,asset.size,deadline,hash);
                    }
                    break;
                }finally{c.disconnect();}
            }
            StringBuilder digest=new StringBuilder();
            for(byte b:hash.digest())digest.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
            if(file.length()!=asset.size||!asset.digest.contentEquals(digest))throw new IOException("APK checksum mismatch");
            PackageInfo installed=pm.getPackageInfo(packageName,PackageManager.GET_SIGNATURES);
            PackageInfo candidate=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNATURES);
            if(candidate==null||!packageName.equals(candidate.packageName)||!asset.version.equals(candidate.versionName)
                    ||candidate.versionCode<=installed.versionCode||installed.signatures==null||candidate.signatures==null
                    ||installed.signatures.length!=1||!Arrays.equals(installed.signatures,candidate.signatures))
                throw new IOException("APK identity, signing certificate or version mismatch");
            keep=true;return file;
        }finally{if(!keep)file.delete();}
    }
}
