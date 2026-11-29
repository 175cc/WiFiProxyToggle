package com.eta.wifiproxy;
import java.util.*;
public final class WifiScopeTest {
    static int checks;
    static void check(boolean b){if(!b)throw new AssertionError("check "+(checks+1));checks++;}
    static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException|IllegalStateException e){checks++;return;}throw new AssertionError("accepted invalid input");}
    public static void main(String[] a)throws Exception{
        WifiProxySpec none=WifiProxySpec.none(), old=WifiProxySpec.manual("previous.example",3128,Arrays.asList("localhost","*.bypass.example")), pac=WifiProxySpec.pac("https://pac.invalid/auto",-1);
        ProxyConfig one=ProxyConfig.parse("test.invalid","8080"),two=ProxyConfig.parse("192.0.2.2","8888");
        for(WifiProxySpec p:Arrays.asList(none,old,pac))check(p.equals(WifiProxySpec.decode(p.encode())));
        reject(()->WifiProxySpec.decode("malformed"));reject(()->WifiProxySpec.decode(none.encode()+"AAA"));
        WifiScopePlan first=WifiScopePlan.prepare(old,one,null);check(first.needsWrite());check(first.original.equals(old));check(first.target.bypass.equals(old.bypass));
        WifiScopePlan repeat=WifiScopePlan.prepare(first.target,one,first.journal());check(!repeat.needsWrite());check(repeat.original.equals(old));
        WifiScopePlan next=WifiScopePlan.prepare(first.target,two,first.journal());check(next.original.equals(old));check(next.target.port==8888);
        check(WifiScopePlan.prepare(next.target,null,next.journal()).target.equals(old));
        WifiScopePlan reset=WifiScopePlan.prepare(old,null,null);check(reset.target.equals(none));check(WifiScopePlan.prepare(old,null,reset.journal()).target.equals(none));
        check(!WifiScopePlan.prepare(none,null,null).needsWrite());check(!WifiScopePlan.prepare(pac,null,null).needsWrite());
        WifiScopePlan fromPac=WifiScopePlan.prepare(pac,one,null);check(WifiScopePlan.prepare(fromPac.target,null,fromPac.journal()).target.equals(pac));
        reject(()->WifiScopePlan.prepare(pac,null,next.journal()));reject(()->WifiScopePlan.prepare(none,one,"invalid"));
        String ka=WifiProxySpec.key("sample1"),kb=WifiProxySpec.key("sample2");WifiScopePlan.requireProfile(ka,ka);check(!ka.equals(kb));reject(()->WifiScopePlan.requireProfile(ka,kb));reject(()->WifiScopePlan.requireProfile(null,ka));
        String text="示例 Wi-Fi | 网络";check(WifiProxySpec.untext(WifiProxySpec.text(text)).equals(text));
        System.out.println("WifiScopeTest passed: "+checks+" checks");
    }
}
