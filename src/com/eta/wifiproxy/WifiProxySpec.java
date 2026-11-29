package com.eta.wifiproxy;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** 只表示代理字段；不是 WifiConfiguration 的序列化，不包含无线密码。 */
final class WifiProxySpec {
    static final int NONE=0, MANUAL=1, PAC=2;
    final int mode, port;
    final String address;
    final List<String> bypass;
    private WifiProxySpec(int m,String a,int p,List<String> b) {
        mode=m; address=Objects.requireNonNull(a); port=p;
        bypass=Collections.unmodifiableList(new ArrayList<>(b));
        if (address.length()>2048 || bypass.size()>128 || address.indexOf('\0')>=0) throw new IllegalArgumentException("代理参数过长或格式错误");
        for(String x:bypass) if(x==null || x.length()>512 || x.indexOf('\0')>=0) throw new IllegalArgumentException("无效的排除列表");
        if(m==NONE && (!a.isEmpty()||p!=0||!b.isEmpty()) || m==MANUAL && (a.isEmpty()||p<1||p>65535) || m==PAC && (a.isEmpty()||p < -1||p>65535||!b.isEmpty()) || m<0||m>2) throw new IllegalArgumentException("无法无损处理这个 Wi-Fi 的代理");
    }
    static WifiProxySpec none(){return new WifiProxySpec(NONE,"",0,Collections.emptyList());}
    static WifiProxySpec manual(String address,int port,List<String> bypass){return new WifiProxySpec(MANUAL,address,port,bypass);}
    static WifiProxySpec pac(String uri,int port){return new WifiProxySpec(PAC,uri,port,Collections.emptyList());}
    WifiProxySpec enable(ProxyConfig config){return manual(config.host,config.port,mode==MANUAL?bypass:Collections.emptyList());}
    String describe(){if(mode==NONE)return "无代理";if(mode==PAC)return "PAC 自动代理";return "手动代理 "+(address.contains(":")?"["+address+"]":address)+":"+port;}
    String encode(){try{ByteArrayOutputStream b=new ByteArrayOutputStream();try(DataOutputStream d=new DataOutputStream(b)){d.writeByte(1);d.writeByte(mode);d.writeUTF(address);d.writeInt(port);d.writeShort(bypass.size());for(String x:bypass)d.writeUTF(x);}String token=Base64.getUrlEncoder().withoutPadding().encodeToString(b.toByteArray());if(token.length()>5000)throw new IllegalArgumentException("代理配置过长，未修改");return token;}catch(IOException e){throw new IllegalStateException(e);}}
    static WifiProxySpec decode(String token){try{if(token==null||token.length()>5000)throw new IOException();try(DataInputStream d=new DataInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(token)))){if(d.readUnsignedByte()!=1)throw new IOException();int mode=d.readUnsignedByte();String addr=d.readUTF();int port=d.readInt(),n=d.readUnsignedShort();if(n>128)throw new IOException();List<String> b=new ArrayList<>();for(int i=0;i<n;i++)b.add(d.readUTF());if(d.available()!=0)throw new IOException();return new WifiProxySpec(mode,addr,port,b);}}catch(Exception e){throw new IllegalArgumentException("Wi-Fi 代理快照无效，未覆盖设置");}}
    static String text(String s){return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));}
    static String untext(String s){return new String(Base64.getUrlDecoder().decode(s),StandardCharsets.UTF_8);}
    static String key(String value)throws Exception{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder s=new StringBuilder(64);for(byte b:bytes){s.append(Character.forDigit((b>>>4)&15,16));s.append(Character.forDigit(b&15,16));}return s.toString();}
    public boolean equals(Object o){if(!(o instanceof WifiProxySpec))return false;WifiProxySpec s=(WifiProxySpec)o;return mode==s.mode&&port==s.port&&address.equals(s.address)&&bypass.equals(s.bypass);}
    public int hashCode(){return Objects.hash(mode,address,port,bypass);}
}
