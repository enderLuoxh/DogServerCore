import java.util.*;
public final class B34MetadataReflection {
  public static void main(String[] args) throws Exception {
    for (String name : args) {
      Class<?> c=Class.forName(name,false,B34MetadataReflection.class.getClassLoader());
      String[] declared=Arrays.stream(c.getDeclaredClasses()).map(Class::getName).sorted().toArray(String[]::new);
      String[] nest=Arrays.stream(c.getNestMembers()).map(Class::getName).sorted().toArray(String[]::new);
      System.out.println(name+"|"+c.getModifiers()+"|"+String.join(",",declared)+"|"+c.getNestHost().getName()+"|"+String.join(",",nest));
    }
  }
}
