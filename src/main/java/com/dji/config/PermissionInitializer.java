package com.dji.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.RequiresPermission;
import com.dji.entity.Authority;
import com.dji.entity.Role;
import com.dji.entity.RoleAuthority;
import com.dji.repository.AuthorityRepository;
import com.dji.repository.RoleAuthorityRepository;
import com.dji.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class PermissionInitializer implements CommandLineRunner {

    private final AuthorityRepository authorityRepository;
    private final RoleAuthorityRepository roleAuthorityRepository;
    private final RoleRepository roleRepository;

    @Override
    @Transactional
    public void run(String... args) {
        log.info("===== 开始同步权限（扫描 @RequiresPermission）=====");

        // 1. 扫描代码中所有 @RequiresPermission
        Set<String> codePerms = scanAnnotations();

        // 2. 查询 DB 中已有的按钮级权限（type=2）
        List<Authority> dbButtons = authorityRepository.selectList(
                new LambdaQueryWrapper<Authority>()
                        .eq(Authority::getType, 2)
                        .isNotNull(Authority::getPermission)
                        .ne(Authority::getPermission, "")
                        .eq(Authority::getDeleteStatus, false));
        Map<String, Authority> dbPermMap = dbButtons.stream()
                .collect(Collectors.toMap(Authority::getPermission, a -> a, (a, b) -> a));
        Set<String> dbPerms = dbPermMap.keySet();

        // 3. 新增：代码有、DB 无
        Set<String> missing = new TreeSet<>(codePerms);
        missing.removeAll(dbPerms);

        if (!missing.isEmpty()) {
            log.info("发现 {} 个新权限需要注册:", missing.size());
            for (String perm : missing) log.info("  + {}", perm);

            // 收集所有缺失的父菜单前缀
            Set<String> missingPrefixes = new TreeSet<>();
            for (String perm : missing) {
                String prefix = perm.contains(":") ? perm.split(":")[0] : perm;
                missingPrefixes.add(prefix);
            }

            List<Authority> menus = authorityRepository.selectList(
                    new LambdaQueryWrapper<Authority>()
                            .eq(Authority::getType, 1)
                            .eq(Authority::getDeleteStatus, false));
            Map<String, Long> menuMap = menus.stream()
                    .collect(Collectors.toMap(Authority::getPermission, Authority::getId, (a, b) -> a));

            // 自动创建缺失的父菜单
            int maxSort = menus.stream()
                    .mapToInt(m -> m.getSort() != null ? m.getSort() : 0)
                    .max().orElse(0);
            for (String prefix : missingPrefixes) {
                if (menuMap.containsKey(prefix)) continue;
                Authority menu = new Authority();
                menu.setName(menuName(prefix));
                menu.setPath(MENU_PATHS.getOrDefault(prefix, "/" + prefix));
                menu.setPermission(prefix);
                menu.setIcon("Coin");
                menu.setType(1);
                menu.setParentId(0L);
                menu.setSort(++maxSort);
                menu.setStatus(true);
                authorityRepository.insert(menu);
                menuMap.put(prefix, menu.getId());
                log.info("  自动创建父菜单: {} → {} (id={})", prefix, menu.getName(), menu.getId());
            }

            Map<Long, Integer> maxSortMap = new HashMap<>();
            for (Authority btn : dbButtons) {
                Long pid = btn.getParentId();
                if (pid != null) maxSortMap.merge(pid, btn.getSort() != null ? btn.getSort() : 0, Math::max);
            }

            for (String perm : missing) {
                String prefix = perm.contains(":") ? perm.split(":")[0] : perm;
                Long parentId = menuMap.get(prefix);
                if (parentId == null) {
                    log.warn("  跳过 {}：找不到父菜单 [{}]", perm, prefix);
                    continue;
                }
                Authority a = new Authority();
                a.setName(describe(perm));
                a.setPath("");
                a.setPermission(perm);
                a.setIcon("");
                a.setType(2);
                a.setParentId(parentId);
                a.setSort(maxSortMap.getOrDefault(parentId, 0) + 1);
                a.setStatus(true);
                authorityRepository.insert(a);
                maxSortMap.merge(parentId, a.getSort(), Math::max);
            }
        }

        // 3.5 确保管理员角色拥有全部权限。
        //
        // 刻意不加 if (!missing.isEmpty()) 这个前置条件：授权只在「首次发现缺失权限」
        // 时补一次的话，一旦权限点已经在库里（环境重装、被误删后重建、
        // 或者有人手工插过），missing 就是空的，这段整个跳过——
        // 结果是权限点存在、却没有任何角色被授权，界面上表现为
        // 「权限管理里看得到，但菜单就是不出来」，而且重启多少次都不会自愈。
        {
            List<Role> adminRoles = roleRepository.selectList(
                    new LambdaQueryWrapper<Role>()
                            .eq(Role::getDeleteStatus, false)
                            .eq(Role::getStatus, true)
                            .and(w -> w.eq(Role::getCode, "ADMIN").or().eq(Role::getName, "管理员")));
            if (!adminRoles.isEmpty()) {
                List<Authority> newAuths = authorityRepository.selectList(
                        new LambdaQueryWrapper<Authority>()
                                .in(Authority::getPermission, codePerms)
                                .eq(Authority::getDeleteStatus, false));
                for (Role adminRole : adminRoles) {
                    Set<Long> existing = roleAuthorityRepository.selectList(
                                    new LambdaQueryWrapper<RoleAuthority>()
                                            .eq(RoleAuthority::getRoleId, adminRole.getId()))
                            .stream().map(RoleAuthority::getAuthorityId).collect(Collectors.toSet());
                    for (Authority auth : newAuths) {
                        if (existing.contains(auth.getId())) continue;
                        RoleAuthority ra = new RoleAuthority();
                        ra.setRoleId(adminRole.getId());
                        ra.setAuthorityId(auth.getId());
                        roleAuthorityRepository.insert(ra);
                        log.info("  自动授权: role={} → perm={}", adminRole.getName(), auth.getPermission());
                    }
                }
            }
        }

        // 4. 删除：DB 有、代码无（只删 type=2 按钮权限）
        Set<String> orphaned = new TreeSet<>(dbPerms);
        orphaned.removeAll(codePerms);

        if (!orphaned.isEmpty()) {
            log.info("发现 {} 个废弃按钮权限需要清理:", orphaned.size());
            for (String perm : orphaned) {
                Authority a = dbPermMap.get(perm);
                log.info("  - {} (id={}, name={})", perm, a.getId(), a.getName());
                LambdaQueryWrapper<com.dji.entity.RoleAuthority> rw = new LambdaQueryWrapper<>();
                rw.eq(com.dji.entity.RoleAuthority::getAuthorityId, a.getId());
                roleAuthorityRepository.delete(rw);
                authorityRepository.deleteById(a.getId());
            }
        }

        // 5. 更新已有权限的中文名（修复短名或含英文前缀的错误名）
        int updatedCount = 0;
        Set<String> shortNames = new HashSet<>(ACTION_NAMES.values());
        for (Authority a : dbButtons) {
            String correctName = describe(a.getPermission());
            if (correctName.equals(a.getName())) continue;
            String rawPrefix = a.getPermission().contains(":") ? a.getPermission().split(":")[0] : "";
            if (shortNames.contains(a.getName()) || (!rawPrefix.isEmpty() && a.getName().contains(rawPrefix))) {
                String oldName = a.getName();
                a.setName(correctName);
                authorityRepository.updateById(a);
                log.info("  更新权限名: {} (id={})  {} → {}", a.getPermission(), a.getId(), oldName, correctName);
                updatedCount++;
            }
        }

        // 6. 更新父菜单名为中文（只更新 MENU_NAMES 中明确配置的）
        List<Authority> allMenus = authorityRepository.selectList(
                new LambdaQueryWrapper<Authority>()
                        .eq(Authority::getType, 1)
                        .eq(Authority::getDeleteStatus, false));
        for (Authority menu : allMenus) {
            String correctName = MENU_NAMES.get(menu.getPermission());
            if (correctName != null && !correctName.equals(menu.getName())) {
                String oldName = menu.getName();
                menu.setName(correctName);
                authorityRepository.updateById(menu);
                log.info("  更新菜单名: {} (id={})  {} → {}", menu.getPermission(), menu.getId(), oldName, correctName);
                updatedCount++;
            }
        }

        if (missing.isEmpty() && orphaned.isEmpty() && updatedCount == 0) {
            log.info("===== 权限同步完成，无变化 =====");
        } else {
            log.info("===== 权限同步完成：新增 {} 个，清理 {} 个，更新 {} 个 =====", missing.size(), orphaned.size(), updatedCount);
        }
    }

    private Set<String> scanAnnotations() {
        Set<String> perms = new HashSet<>();
        // 数据范围等仅业务代码引用、无 Controller 注解的权限，仍需入库供角色分配
        perms.add(com.dji.security.DataScope.VIEW_ALL_ORDERS);
        List<Class<?>> controllers = Arrays.asList(
                com.dji.controller.AuditLogController.class,
                com.dji.controller.AuthorityController.class,
                com.dji.controller.CashFlowController.class,
                com.dji.controller.CategoryController.class,
                com.dji.controller.DashboardController.class,
                com.dji.controller.EquipmentController.class,
                com.dji.controller.LogisticsCompanyController.class,
                com.dji.controller.LogisticsBillController.class,
                com.dji.controller.LogisticsController.class,
                com.dji.controller.LogisticsTrackController.class,
                com.dji.controller.ProfitShareController.class,
                com.dji.controller.RentalOrderController.class,
//                com.dji.controller.RentalScheduleController.class,
                com.dji.controller.RoleController.class,
                com.dji.controller.UserController.class,
                com.dji.controller.XianyuController.class,
                com.dji.controller.RegionController.class,
                com.dji.controller.OssController.class,
                com.dji.controller.PlatformController.class,
                com.dji.controller.DepositPlatformController.class,
                com.dji.controller.OpsPlanController.class,
                com.dji.controller.PromoterController.class,
                com.dji.controller.MonitorController.class,
                com.dji.controller.XianyuSellerController.class,
                com.dji.controller.NiuniuController.class,
                com.dji.controller.ScheduleOptimizationController.class,
                // 新增 Controller 必须登记到这里。不登记的后果不是「没自动创建」，
                // 而是下面第 4 步会把它的权限当成废弃权限删掉——
                // 表现为「手工插了权限，重启后台就没了，菜单跟着消失」
                com.dji.controller.AccessoryController.class,
                com.dji.controller.BiController.class,
                com.dji.controller.XianguanjiaAccountController.class,
                com.dji.controller.XianguanjiaOrderController.class,
                com.dji.controller.PayrollController.class,
                com.dji.controller.StorageCardOrderController.class,
                com.dji.controller.StorageCardFinanceController.class,
                com.dji.controller.StorageCardProductController.class
        );
        for (Class<?> clazz : controllers) {
            for (Method method : clazz.getDeclaredMethods()) {
                RequiresPermission rp = method.getAnnotation(RequiresPermission.class);
                if (rp != null) perms.add(rp.value());
            }
        }
        return perms;
    }

    /** 根据权限前缀推断中文菜单名 */
    static String menuName(String prefix) {
        String n = MENU_NAMES.get(prefix);
        if (n != null) return n;
        // 默认：首字母大写替换中划线/点号为空格
        return Arrays.stream(prefix.split("[-.]"))
                .map(s -> Character.toUpperCase(s.charAt(0)) + s.substring(1))
                .collect(Collectors.joining(" "));
    }

    /** 取模块名（去掉尾部"管理"） */
    static String moduleName(String prefix) {
        String n = MENU_NAMES.get(prefix);
        if (n == null) return prefix;
        return n.endsWith("管理") ? n.substring(0, n.length() - 2) : n;
    }

    /**
     * 权限码 → 中文名。
     *
     * <p>按<b>最后一个冒号</b>切分，而不是第一个：权限码可能是三段式
     * （如 {@code xianyu:seller:orderList}），按第一个冒号切会把
     * {@code seller:orderList} 整段当成动作名，查不到就只能原样显示权限码。</p>
     */
    static String describe(String perm) {
        // 覆盖表优先：有些权限的语义靠「模块名 + 动作词」拼不出来，
        // 硬套模板反而会拼出误导性的名字（例如把「本地已同步订单」和
        // 「闲鱼侧实时订单」拼成同一个名字），这类直接写死
        String explicit = PERM_NAMES.get(perm);
        if (explicit != null) return explicit;

        int idx = perm.lastIndexOf(':');
        if (idx < 0) return perm;
        String action = perm.substring(idx + 1);
        String mod = moduleName(perm.substring(0, idx));

        switch (action) {
            case "list": return "查询" + mod + "列表";
            case "query": return "查询" + mod + "详情";
            case "create": return "新增" + mod;
            case "update": return "修改" + mod;
            case "delete": return "删除" + mod;
            case "view-all": return "查看全部" + mod;
            case "detail": return "查询" + mod + "详情";
            case "risk": return "查询" + mod + "风控";
            case "view": return "查看" + mod;
            // 不可逆写操作，名字里点明，免得在角色授权页被当成普通「完成」随手勾上
            case "complete": return "完结" + mod + "（不可逆）";
        }
        String name = ACTION_NAMES.get(action);
        return name != null ? name : perm;
    }

    /** 完整权限码 → 中文名，优先于下面的模块名 + 动作词拼接规则 */
    private static final Map<String, String> PERM_NAMES = new LinkedHashMap<>();
    static {
        PERM_NAMES.put("equipment:sell", "卖出设备");
        PERM_NAMES.put("equipment:settle", "结算卖出设备");
        PERM_NAMES.put("xianyu:seller:cookie",      "更新卖家中心 Cookie");
        PERM_NAMES.put("xianyu:seller:list",        "查询本地已同步卖家订单");
        PERM_NAMES.put("xianyu:seller:orderList",   "查询闲鱼侧卖家订单列表");
        PERM_NAMES.put("xianyu:seller:orderDetail", "查询闲鱼侧卖家订单详情");
        PERM_NAMES.put("xianyu:seller:sync",        "同步卖家订单并转租赁单");
        PERM_NAMES.put("xianyu:orderList",          "查询闲鱼订单列表");
        PERM_NAMES.put("niuniu:sync",               "同步牛牛免押订单");
        PERM_NAMES.put("logistics-bill:list",       "查询物流账单");
        PERM_NAMES.put("logistics-bill:import",     "导入物流账单");
        PERM_NAMES.put("logistics-bill:bind",       "绑定物流账单订单");
        PERM_NAMES.put("logistics-bill:apply",      "批量回填物流费用");
        PERM_NAMES.put("logistics-bill:rollback",   "回滚物流费用批次");
        PERM_NAMES.put("xianguanjia:account:list",   "查询闲管家店铺列表");
        PERM_NAMES.put("xianguanjia:account:manage", "管理闲管家店铺（新增/编辑/凭据/删除）");
        PERM_NAMES.put("xianguanjia:account:sync",   "同步闲管家店铺订单");
        PERM_NAMES.put("xianguanjia:order:list",     "查询闲管家订单列表");
        PERM_NAMES.put("xianguanjia:order:manage",   "管理闲管家订单（发货/转单/提醒/验货）");
    }

    static {
        PERM_NAMES.put("payroll:view", "查看员工工资明细");
        PERM_NAMES.put("payroll:update", "编辑工资草稿");
        PERM_NAMES.put("payroll:confirm", "确认或撤回工资");
        PERM_NAMES.put("payroll:pay", "登记工资支付凭证");
        PERM_NAMES.put("storage-card:list", "查询存储卡订单");
        PERM_NAMES.put("storage-card:query", "查看存储卡订单详情");
        PERM_NAMES.put("storage-card:create", "新增存储卡订单");
        PERM_NAMES.put("storage-card:update", "修改存储卡订单");
        PERM_NAMES.put("storage-card:after-sale", "登记存储卡售后");
        PERM_NAMES.put("storage-card:finance", "查看存储卡成本与利润");
        PERM_NAMES.put("storage-card:finance-update", "核算存储卡成本与售后");
        PERM_NAMES.put("storage-card:delete", "删除或恢复存储卡订单");
        PERM_NAMES.put("storage-card:product:list", "查看存储卡商品明细");
        PERM_NAMES.put("storage-card:product:update", "维护存储卡商品规格");
    }

    private static final Map<String, String> MENU_NAMES = new LinkedHashMap<>();
    static {
        MENU_NAMES.put("dashboard", "工作台");
        MENU_NAMES.put("user", "用户管理");
        MENU_NAMES.put("equipment", "设备管理");
        MENU_NAMES.put("category", "分类管理");
        MENU_NAMES.put("audit-log", "操作日志");
        MENU_NAMES.put("role", "角色管理");
        MENU_NAMES.put("authority", "权限管理");
        MENU_NAMES.put("oss", "文件管理");
        MENU_NAMES.put("xianyu", "闲鱼管理");
        MENU_NAMES.put("region", "地区管理");
        MENU_NAMES.put("rental-schedule", "排期管理");
        MENU_NAMES.put("deposit-platform", "免押平台");
        MENU_NAMES.put("platform", "运营平台");
        MENU_NAMES.put("rental-order", "租赁订单");
        MENU_NAMES.put("logistics-company", "快递公司");
        MENU_NAMES.put("logistics-track", "物流追踪");
        MENU_NAMES.put("logistics-bill", "物流账单");
        MENU_NAMES.put("cash-flow", "资金流水");
        MENU_NAMES.put("profit-share", "分成管理");
        MENU_NAMES.put("ops-plan", "运营计划");
        MENU_NAMES.put("promoter", "推广员管理");
        MENU_NAMES.put("monitor", "运维监控");
        MENU_NAMES.put("niuniu", "牛牛免押");
        MENU_NAMES.put("accessory", "配件档案");
        MENU_NAMES.put("bi", "经营分析");
        // 三段式权限码的模块名：describe() 会拿最后一个冒号之前的整串来查
        MENU_NAMES.put("xianyu:seller", "闲鱼卖家");
        // 闲管家：闲鱼开放平台正规接入方案，跟 xianyu:seller（Cookie 备用方案）并列的独立菜单
        MENU_NAMES.put("xianguanjia", "闲管家");
        MENU_NAMES.put("xianguanjia:account", "闲管家店铺");
        MENU_NAMES.put("xianguanjia:order", "闲管家订单");
    }

    private static final Map<String, String> MENU_PATHS = new HashMap<>();
    static {
        MENU_NAMES.put("payroll", "工资管理");
        MENU_PATHS.put("payroll", "/payroll");
        MENU_NAMES.put("storage-card", "存储卡");
        MENU_PATHS.put("storage-card", "/storage-card/orders");
    }

    private static final Map<String, String> ACTION_NAMES = new LinkedHashMap<>();
    static {
        ACTION_NAMES.put("create", "新增");
        ACTION_NAMES.put("add", "新增");
        ACTION_NAMES.put("update", "修改");
        ACTION_NAMES.put("edit", "编辑");
        ACTION_NAMES.put("delete", "删除");
        ACTION_NAMES.put("remove", "删除");
        ACTION_NAMES.put("list", "查询列表");
        ACTION_NAMES.put("page", "分页查询");
        ACTION_NAMES.put("query", "查询详情");
        ACTION_NAMES.put("get", "查询详情");
        ACTION_NAMES.put("express", "更新快递信息");
        ACTION_NAMES.put("status", "更新状态");
        ACTION_NAMES.put("all", "查看全部");
        ACTION_NAMES.put("saveMembers", "保存分成成员");
        ACTION_NAMES.put("calculate", "计算分成");
        ACTION_NAMES.put("settle", "结算");
        ACTION_NAMES.put("view", "查看");
        ACTION_NAMES.put("export", "导出");
        ACTION_NAMES.put("assignRoles", "分配角色");
        ACTION_NAMES.put("assignAuthorities", "分配权限");
        ACTION_NAMES.put("upload", "上传文件");
        ACTION_NAMES.put("orderList", "查询订单列表");
        ACTION_NAMES.put("view-all", "查看全部");
        ACTION_NAMES.put("sync", "同步牛牛订单");
        // 下面几个的正式中文名在 describe() 的 switch 里（带模块名）。
        // 这里仍要登记短名：第 5 步靠 ACTION_NAMES 的值集合识别
        // 「数据库里存的是旧短名，需要改写成带模块名的」
        ACTION_NAMES.put("detail", "查询详情");
        ACTION_NAMES.put("risk", "查询风控");
        ACTION_NAMES.put("complete", "完结");
    }
}
