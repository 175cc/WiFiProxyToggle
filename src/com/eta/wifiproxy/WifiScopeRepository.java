package com.eta.wifiproxy;

import android.content.Context;
import android.content.SharedPreferences;

/** 业务入口。只接收设备自身、已安装 APK 的固定 helper 输出，持久化内容仅限代理字段。 */
final class WifiScopeRepository {
    static final class State {
        final String key,name; final WifiProxySpec proxy;
        State(String k,String n,WifiProxySpec p){key=k;name=n;proxy=p;}
        String describe(){return "● Wi-Fi「"+name+"」："+proxy.describe();}
    }
    private final SharedPreferences backup;
    private final String apk;
    private final RootCommandRunner runner=new RootCommandRunner();
    WifiScopeRepository(Context context){backup=context.getSharedPreferences("wifi_proxy_profiles_v1",Context.MODE_PRIVATE);apk=context.getApplicationInfo().sourceDir;}
    private static String q(String v){return "'"+v.replace("'","'\"'\"'")+"'";}
    private State invoke(String... args)throws Exception {
        if(android.os.Process.myUid()/100000!=0)throw new IllegalStateException("仅支持机主用户的当前 Wi-Fi");
        StringBuilder cmd=new StringBuilder("export CLASSPATH=").append(q(apk)).append("; exec /system/bin/app_process /system/bin com.eta.wifiproxy.WifiScopeBridge");
        for(String a:args)cmd.append(' ').append(q(a));
        RootCommandRunner.Result r=runner.run("exec su 2000 -c "+q(cmd.toString()));
        String wire=null;for(String line:r.output.split("\\r?\\n"))if(line.startsWith("WIFI2|")){if(wire!=null)throw new IllegalStateException("Wi-Fi 响应重复，结果未确认");wire=line;}
        if(wire!=null){String[] v=wire.split("\\|",-1);if(v.length==3&&v[1].equals("ERR"))throw new IllegalStateException(WifiProxySpec.untext(v[2]));
            if(r.success&&v.length==5&&v[1].equals("OK")&&v[2].matches("[0-9a-f]{64}"))return new State(v[2],WifiProxySpec.untext(v[3]),WifiProxySpec.decode(v[4]));}
        throw new IllegalStateException(r.error.isEmpty()?"Wi-Fi 助手无有效结果，请检查 Root 授权（退出码 "+r.exitCode+"）":r.error+"；请刷新确认，不会自动重试");
    }
    State read()throws Exception{return invoke("read");}
    State change(String displayedNetwork,ProxyConfig config)throws Exception {
        State now=read();WifiScopePlan.requireProfile(displayedNetwork,now.key);
        String journal=backup.getString(now.key,null);WifiScopePlan plan=WifiScopePlan.prepare(now.proxy,config,journal);
        if((plan.needsWrite()||plan.enabling)&&!backup.edit().putString(now.key,plan.journal()).commit())throw new IllegalStateException("无法保存这个 Wi-Fi 的恢复记录，未执行");
        State after=plan.needsWrite()?invoke("cas",now.key,plan.before.encode(),plan.target.encode()):now;
        WifiScopePlan.requireProfile(now.key,after.key);if(!after.proxy.equals(plan.target))throw new IllegalStateException("本网络代理未通过读回核对");
        if(!plan.enabling&&!backup.edit().remove(now.key).commit())throw new IllegalStateException("已读回，但本地恢复记录未清除");
        return after;
    }
}
