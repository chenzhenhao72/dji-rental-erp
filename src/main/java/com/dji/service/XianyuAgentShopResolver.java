package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.User;
import com.dji.entity.XianyuSellerAccount;
import com.dji.repository.UserRepository;
import com.dji.repository.XianyuSellerAccountRepository;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.List;

/** Exact shop -> enabled merchant -> active income owner. Never chooses a default. */
@Service
@RequiredArgsConstructor
public class XianyuAgentShopResolver {
    private final XianyuSellerAccountRepository accounts;
    private final PlatformService platforms;
    private final UserRepository users;

    @Getter
    @RequiredArgsConstructor
    public static class Shop {
        private final XianyuSellerAccount account;
        private final PlatformMerchant merchant;
        private final String ownerUsername;
    }

    public Shop resolve(String sellerName, String expectedOwnerUsername) {
        String name = trim(sellerName);
        if (name.isEmpty()) throw new IllegalArgumentException("shop_mapping_missing");
        List<XianyuSellerAccount> rows = accounts.selectList(new LambdaQueryWrapper<XianyuSellerAccount>()
                .eq(XianyuSellerAccount::getName, name).eq(XianyuSellerAccount::getEnabled, true)
                .eq(XianyuSellerAccount::getDeleteStatus, false));
        List<XianyuSellerAccount> exact = new ArrayList<>();
        if (rows != null) for (XianyuSellerAccount row : rows) {
            if (row != null && name.equals(trim(row.getName())) && Boolean.TRUE.equals(row.getEnabled())
                    && !Boolean.TRUE.equals(row.getDeleteStatus())) exact.add(row);
        }
        if (exact.isEmpty()) throw new IllegalArgumentException("shop_mapping_missing");
        if (exact.size() != 1) throw new IllegalArgumentException("shop_mapping_ambiguous");
        XianyuSellerAccount account = exact.get(0);
        PlatformMerchant merchant = account.getPlatformMerchantId() == null
                ? null : platforms.getMerchantById(account.getPlatformMerchantId());
        if (merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus())) {
            throw new IllegalArgumentException("merchant_unavailable");
        }
        User owner = merchant.getOwnerUserId() == null ? null : users.findById(merchant.getOwnerUserId());
        if (owner == null || !Boolean.TRUE.equals(owner.getStatus()) || Boolean.TRUE.equals(owner.getDeleteStatus())
                || trim(owner.getUsername()).isEmpty()) throw new IllegalArgumentException("owner_unavailable");
        if (!trim(expectedOwnerUsername).isEmpty() && !trim(expectedOwnerUsername).equals(owner.getUsername())) {
            throw new IllegalArgumentException("owner_mapping_mismatch");
        }
        return new Shop(account, merchant, owner.getUsername());
    }

    private static String trim(String value) { return value == null ? "" : value.trim(); }
}
