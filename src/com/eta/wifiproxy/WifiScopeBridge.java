package com.eta.wifiproxy;

import android.net.Uri;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcelable;
import java.lang.reflect.*;
import java.util.*;

/** 安装包内的短时 shell 助手，不导出组件。借用机主已授权的 su，降为真实 shell UID，
 * 只对系统返回的当前连接的完整网络配置写代理；不查其他网络，不访问口令字段，不改 global。 */
public final class WifiScopeBridge {
    private static final String SHELL="com.android.shell";
    private final Object service;
    private final Method connection, connectedConfig, update;
    private final Class<?> proxyType;
    private final Bundle attribution;
    private static final class Refused extends Exception { Refused(String s){super(s);} }
    private static final class Active {
        final WifiConfiguration config; final String profile,name; final WifiProxySpec spec;
        Active(WifiConfiguration c,String k,String n,WifiProxySpec p){config=c;profile=k;name=n;spec=p;}
    }
    private WifiScopeBridge() throws Exception {
        if(android.os.Process.myUid()!=2000)throw new Refused("当前 Wi-Fi 功能需要已授权的 Root 来启动系统 Shell");
        if(((Number)Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null)).intValue()!=0)throw new Refused("暂不支持跨用户修改 Wi-Fi");
        Class<?> api=Class.forName("android.net.wifi.IWifiManager");
        IBinder b=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"wifi");
        if(b==null)throw new Refused("系统 Wi-Fi 服务不可用");
        service=Class.forName(api.getName()+"$Stub").getMethod("asInterface",IBinder.class).invoke(null,b);
        connection=api.getMethod("getConnectionInfo",String.class,String.class);
        connectedConfig=api.getMethod("getPrivilegedConnectedNetwork",String.class,String.class,Bundle.class);
        update=api.getMethod("addOrUpdateNetwork",WifiConfiguration.class,String.class,Bundle.class);
        proxyType=Class.forName("android.net.ProxyInfo");
        Class<?> builder=Class.forName("android.content.AttributionSource$Builder");
        Object a=builder.getConstructor(int.class).newInstance(android.os.Process.myUid());
        builder.getMethod("setPackageName",String.class).invoke(a,SHELL);
        attribution=new Bundle();attribution.putParcelable("EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE",(Parcelable)builder.getMethod("build").invoke(a));
    }
    private static Object get(Object o,String n)throws Exception{return o.getClass().getMethod(n).invoke(o);}
    private WifiInfo info() throws Exception {
        WifiInfo i=(WifiInfo)connection.invoke(service,SHELL,null);
        if(i==null||i.getNetworkId()<0||i.getSupplicantState()!=SupplicantState.COMPLETED)throw new Refused("没有已连接且已保存的 Wi-Fi");
        return i;
    }
    private static boolean flag(WifiConfiguration c,String n)throws Exception {return WifiConfiguration.class.getField(n).getBoolean(c);}
    private Active active() throws Exception {
        WifiInfo i=info();
        WifiConfiguration c=(WifiConfiguration)connectedConfig.invoke(service,SHELL,null,attribution);
        if(c==null||c.networkId<0||i.getNetworkId()!=c.networkId||c.SSID==null||c.SSID.isEmpty()||!c.SSID.equals(i.getSSID())||"<unknown ssid>".equalsIgnoreCase(i.getSSID()))throw new Refused("当前连接与保存的网络无法对应，未选取其他网络");
        if((Boolean)get(c,"isPasspoint")||flag(c,"ephemeral")||flag(c,"fromWifiNetworkSuggestion")||flag(c,"fromWifiNetworkSpecifier"))throw new Refused("临时网络、应用建议或 Passpoint 不在此功能范围内");
        Object key=get(c,"getProfileKey");if(!(key instanceof String)||((String)key).isEmpty())throw new Refused("系统未返回可识别的网络配置");
        TreeSet<Integer> types=new TreeSet<>();for(Object sp:(List<?>)get(c,"getSecurityParamsList")) types.add(((Number)get(sp,"getSecurityType")).intValue());
        int current=((Number)get(i,"getCurrentSecurityType")).intValue();if(types.isEmpty()||!types.contains(current))throw new Refused("当前连接的安全类型与网络配置不一致");
        int creator=WifiConfiguration.class.getField("creatorUid").getInt(c);
        String profile=WifiProxySpec.key("0\u0000"+c.networkId+"\u0000"+creator+"\u0000"+c.SSID+"\u0000"+key+"\u0000"+types);
        WifiInfo verify=info();if(verify.getNetworkId()!=c.networkId||!c.SSID.equals(verify.getSSID()))throw new Refused("读取时 Wi-Fi 已切换");
        String display=c.SSID;if(display.length()>=2&&display.startsWith("\"")&&display.endsWith("\""))display=display.substring(1,display.length()-1);
        display=display.replaceAll("[\\p{Cntrl}\\p{Cf}]","?");if(display.isEmpty())display="当前网络";
        return new Active(c,profile,display,proxy(c));
    }
    private static WifiProxySpec proxy(WifiConfiguration c)throws Exception {
        String mode=String.valueOf(get(c,"getProxySettings"));Object p=get(c,"getHttpProxy");
        if(mode.equals("NONE")&&p==null)return WifiProxySpec.none();
        if(p!=null){int port=((Number)get(p,"getPort")).intValue();
            if(mode.equals("STATIC")){String host=(String)get(p,"getHost");String[] bypass=(String[])get(p,"getExclusionList");if(host!=null)return WifiProxySpec.manual(host,port,bypass==null?Collections.emptyList():Arrays.asList(bypass));}
            if(mode.equals("PAC")){Object uri=get(p,"getPacFileUrl");if(uri!=null)return WifiProxySpec.pac(uri.toString(),port);}
        }throw new Refused("该 Wi-Fi 使用了不支持的代理配置，未覆盖");
    }
    /** 修改的只是本进程里的系统配置副本；只有 update.invoke 的一个调用能提交。 */
    private void prepare(WifiConfiguration copy,WifiProxySpec target)throws Exception {
        Object p=null;
        if(target.mode==WifiProxySpec.MANUAL)p=proxyType.getMethod("buildDirectProxy",String.class,int.class,List.class).invoke(null,target.address,target.port,target.bypass);
        else if(target.mode==WifiProxySpec.PAC){Uri uri=Uri.parse(target.address);p=target.port>0?proxyType.getMethod("buildPacProxy",Uri.class,int.class).invoke(null,uri,target.port):proxyType.getMethod("buildPacProxy",Uri.class).invoke(null,uri);}
        WifiConfiguration.class.getMethod("setHttpProxy",proxyType).invoke(copy,new Object[]{p});
        if(!target.equals(proxy(copy)))throw new Refused("系统不能无损保存该代理配置，未提交");
    }
    private Active change(String key,WifiProxySpec expected,WifiProxySpec target)throws Exception {
        Active c=active();if(!c.profile.equals(key)||!c.spec.equals(expected))throw new Refused("目标 Wi-Fi 或原代理已变化，未提交；请刷新");
        if(c.spec.equals(target))return c;
        prepare(c.config,target);
        WifiInfo last=info();if(last.getNetworkId()!=c.config.networkId||!c.config.SSID.equals(last.getSSID()))throw new Refused("提交前 Wi-Fi 已切换，未写入");
        int result;
        try{result=((Number)update.invoke(service,c.config,SHELL,attribution)).intValue();}
        catch(Exception unknown){throw new Refused("提交结果未知，请刷新读回；不会自动重试");}
        if(result<0)throw new Refused("系统拒绝保存此 Wi-Fi 的代理，未确认生效");
        if(result!=c.config.networkId)throw new Refused("系统返回了不同的网络编号；请核对，没有再次提交");
        for(int n=0;n<5;n++){
            if(n>0)Thread.sleep(220);
            Active after;try{after=active();}catch(Exception e){continue;}
            if(!after.profile.equals(key))throw new Refused("已提交，但读回前切换了 Wi-Fi，结果未确认");
            if(after.spec.equals(target))return after;
        }throw new Refused("已提交，但同一网络的代理读回未匹配；保留恢复记录，未重复提交");
    }
    private void run(String[] a)throws Exception {
        Active c;
        if(a.length==1&&"read".equals(a[0]))c=active();
        else if(a.length==4&&"cas".equals(a[0])&&a[1].matches("[0-9a-f]{64}"))c=change(a[1],WifiProxySpec.decode(a[2]),WifiProxySpec.decode(a[3]));
        else if(a.length==1&&"check".equals(a[0])){
            // 设备自检：在返回的本地副本往返测试，不调用系统更新方法。
            Active first=active();prepare(first.config,WifiProxySpec.manual("proxy-check.invalid",8080,Collections.singletonList("localhost")));
            prepare(first.config,WifiProxySpec.none());prepare(first.config,first.spec);Active live=active();
            if(!first.profile.equals(live.profile)||!first.spec.equals(live.spec))throw new Refused("自检期间当前网络状态变化");
            System.out.println("WIFI2|CHECK|profile-confirmed|manual-none-original-on-copy|system-unchanged");return;
        }else throw new Refused("未知的 Wi-Fi 操作");
        System.out.println("WIFI2|OK|"+c.profile+"|"+WifiProxySpec.text(c.name)+"|"+c.spec.encode());
    }
    public static void main(String[] a){int rc=0;try{if(Looper.myLooper()==null)Looper.prepareMainLooper();new WifiScopeBridge().run(a);}
        catch(Throwable t){while(t instanceof InvocationTargetException&&((InvocationTargetException)t).getTargetException()!=null)t=((InvocationTargetException)t).getTargetException();
            String msg=t instanceof Refused?t.getMessage():t instanceof SecurityException?"系统拒绝此 Wi-Fi 接口的权限":t instanceof ReflectiveOperationException?"此系统缺少所需的 Wi-Fi 接口（"+t.getClass().getSimpleName()+"）":"Wi-Fi 接口未完成（"+t.getClass().getSimpleName()+"）";
            System.out.println("WIFI2|ERR|"+WifiProxySpec.text(msg));rc=2;}
        System.out.flush();System.exit(rc);
    }
}
