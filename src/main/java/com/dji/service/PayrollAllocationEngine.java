package com.dji.service;
import com.dji.entity.*;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
/** Pure immutable-basis builder. Allocation in integral mills avoids rounding leakage. */ public final class PayrollAllocationEngine    {
    private PayrollAllocationEngine()   {
    }
    public static List<PayrollAllocation> allocate(String month,BigDecimal total,List<Equipment> equipment,Map<Long,EquipmentSale> sales)   {
        YearMonth ym=YearMonth.parse(month);
        money(total);
        List<PayrollAllocation> out=new ArrayList<>();
        List<Equipment> sorted=new ArrayList<>(equipment);
        sorted.sort(Comparator.comparing(Equipment::getId));
        for(Equipment e:sorted)   {
            EquipmentSale sale=sales.get(e.getId());
            LocalDate from=e.getPurchaseDate(),to=sale==null||sale.getSoldAt()==null?ym.atEndOfMonth():sale.getSoldAt().toLocalDate();
            if(to.isBefore(ym.atDay(1))||(from!=null&&from.isAfter(ym.atEndOfMonth())))continue;
            BigDecimal price=sale==null?e.getPrice():sale.getPurchasePriceSnapshot();
            if(from==null||price==null||price.signum()<=0||("SOLD".equals(e.getStatus())&&(sale==null||sale.getSoldAt()==null)))   {
                if(total.signum()>0)throw new IllegalArgumentException("设备购买/出售日期或购买成本缺失: "+e.getId());
                else continue;
            }
            from=from.isBefore(ym.atDay(1))?ym.atDay(1):from;
            to=to.isAfter(ym.atEndOfMonth())?ym.atEndOfMonth():to;
            if(to.isBefore(from))throw new IllegalArgumentException("设备日期范围无效");
            PayrollAllocation a=new PayrollAllocation();
            a.setEquipmentId(e.getId());
            a.setEquipmentSn(e.getSn());
            a.setEquipmentName(e.getName());
            a.setCategoryId(e.getCategoryId());
            a.setPurchasePrice(price);
            a.setHeldFrom(from);
            a.setHeldTo(to);
            a.setHeldDays((int)ChronoUnit.DAYS.between(from,to)+1);
            a.setWeight(price.multiply(BigDecimal.valueOf(a.getHeldDays())).setScale(3,RoundingMode.UNNECESSARY));
            out.add(a);
        }
        BigDecimal weight=out.stream().map(PayrollAllocation::getWeight).reduce(BigDecimal.ZERO,BigDecimal::add);
        if(total.signum()>0&&weight.signum()==0)throw new IllegalArgumentException("没有可分摊设备");
        BigInteger mills=total.movePointRight(3).toBigIntegerExact(),used=BigInteger.ZERO;
        Map<Long,BigDecimal> rem=new HashMap<>();
        for(PayrollAllocation a:out)   {
            BigDecimal numerator=new BigDecimal(mills).multiply(a.getWeight());
            BigDecimal[] qr=weight.signum()==0?new BigDecimal[]   {
                BigDecimal.ZERO,BigDecimal.ZERO
            }
            :numerator.divideAndRemainder(weight);
            BigInteger floor=qr[0].toBigInteger();
            a.setAmount(new BigDecimal(floor,3));
            used=used.add(floor);
            rem.put(a.getEquipmentId(),qr[1]);
        }
        List<PayrollAllocation> rank=new ArrayList<>(out);
        rank.sort(Comparator.<PayrollAllocation,BigDecimal>comparing(a->rem.get(a.getEquipmentId())).reversed().thenComparing(PayrollAllocation::getEquipmentId));
        int left=mills.subtract(used).intValueExact();
        for(int i=0;i<left;i++)rank.get(i).setAmount(rank.get(i).getAmount().add(new BigDecimal("0.001")));
        return out;
    }
    public static BigDecimal money(BigDecimal n)   {
        if(n==null||n.signum()<0||n.precision()-n.scale()>15)throw new IllegalArgumentException("金额无效");
        try   {
            return n.setScale(3,RoundingMode.UNNECESSARY);
        }
        catch(ArithmeticException e)   {
            throw new IllegalArgumentException("金额最多三位小数");
        }
    }
}
