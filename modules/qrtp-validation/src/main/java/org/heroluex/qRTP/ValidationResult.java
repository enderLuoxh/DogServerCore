package org.heroluex.qRTP;

record ValidationResult(boolean safe, String reason) {
   static ValidationResult valid() {
      return new ValidationResult(true, "safe");
   }

   static ValidationResult unsafe(String var0) {
      return new ValidationResult(false, var0);
   }
}
