package com.eta.wifiproxy;

/** 每个标识单独保存代理快照。绝不依据名字/同号列表猜测连接，也不回退为全局写入。 */
final class WifiScopePlan {
    final WifiProxySpec original, before, target;
    final boolean enabling;
    private WifiScopePlan(WifiProxySpec o,WifiProxySpec b,WifiProxySpec t,boolean e){original=o;before=b;target=t;enabling=e;}
    static void requireProfile(String shown,String active){if(shown==null || !shown.matches("[0-9a-f]{64}") || !shown.equals(active))throw new IllegalStateException("连接的 Wi-Fi 已变化，请刷新后再操作");}
    static WifiScopePlan prepare(WifiProxySpec current,ProxyConfig config,String journal){
        boolean on=config!=null;WifiProxySpec base=on?current:WifiProxySpec.none();
        if(journal!=null){String[] parts=journal.split("\\.",-1);if(parts.length!=3)throw new IllegalStateException("当前 Wi-Fi 的恢复记录已损坏，未修改");
            base=WifiProxySpec.decode(parts[0]);WifiProxySpec prev=WifiProxySpec.decode(parts[1]), goal=WifiProxySpec.decode(parts[2]);
            if(!current.equals(base)&&!current.equals(prev)&&!current.equals(goal))throw new IllegalStateException("该 Wi-Fi 的代理已在外部修改；未覆盖，也未动全局代理");
        }
        // 没有本应用的快照时，仅关闭手动代理，不能意外清除原有 PAC。
        WifiProxySpec target=on?current.enable(config):(journal==null&&current.mode!=WifiProxySpec.MANUAL?current:base);
        return new WifiScopePlan(base,current,target,on);
    }
    boolean needsWrite(){return !before.equals(target);}
    String journal(){return original.encode()+"."+before.encode()+"."+target.encode();}
}
