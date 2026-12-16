package com.dji.service.benefit;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.SecurityUtils;
import com.dji.service.SourceAccountLockManager;
import com.dji.service.AuditLogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
@Service @RequiredArgsConstructor
public class BenefitProductService {
    private final XianyuSellerAccountRepository accounts;
    private final XianyuSellerOrderRepository sources;
    private final PlatformMerchantRepository merchants;
    private final AuditLogService audit;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    public List<String> configure(Long accountId,List<String> productInputs) {
        if(!SecurityUtils.isAdmin() && !SecurityUtils.hasPermission("xianyu:seller:cookie")) throw new SecurityException("缺少卖家账号管理权限");
        return SourceAccountLockManager.shared().withSellerLock(accountId,()->new org.springframework.transaction.support.TransactionTemplate(transactions).execute(status->{
            XianyuSellerAccount account=accounts.lockById(accountId);
            if(account==null)throw new IllegalArgumentException("卖家账号不存在");
            PlatformMerchant merchant=merchants.selectById(account.getPlatformMerchantId());
            if(merchant==null || (!SecurityUtils.isAdmin() && !Objects.equals(merchant.getOwnerUserId(),SecurityUtils.getCurrentUserId())))throw new SecurityException("无权限配置该卖家账号");
            List<String> ids=BenefitPolicy.normalizeProductIds(productInputs);
            try {
                String value=new ObjectMapper().writeValueAsString(ids);
                accounts.update(null,new LambdaUpdateWrapper<XianyuSellerAccount>().eq(XianyuSellerAccount::getId,accountId).set(XianyuSellerAccount::getBenefitItemIdsJson,value));
                // Sticky role: removing a product config never turns historic benefit sales into rentals.
                if(!ids.isEmpty()) sources.update(null,new LambdaUpdateWrapper<XianyuSellerOrder>()
                        .eq(XianyuSellerOrder::getAccountId,accountId).in(XianyuSellerOrder::getItemId,ids).set(XianyuSellerOrder::getBusinessType,"BENEFIT"));
                audit.record("随心换权益","配置商品",String.valueOf(accountId),"{\"productIds\":"+value+"}");return ids;
            }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("权益配置序列化失败",e);}
        }));
    }
}
