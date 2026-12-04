package cn.dogserver.buyback;

import com.economyshop.ProFeatures;
import com.economyshop.engine.PricingService;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

final class PricingHook {
   private PricingHook() {
   }

   static ProFeatures wrap(ProFeatures var0, PricingService var1) {
      return (ProFeatures)Proxy.newProxyInstance(ProFeatures.class.getClassLoader(), new Class[]{ProFeatures.class}, (var2, var3, var4) -> {
         if (var3.getName().equals("getPricingService") && var3.getParameterCount() == 0) {
            return var1;
         }

         try {
            return var3.invoke(var0, var4);
         } catch (InvocationTargetException var6) {
            throw var6.getCause();
         }
      });
   }
}
