package cn.dogserver.core;
import java.io.*;import java.util.logging.*;import java.util.zip.*;
/** Test-only file/resource host; no JavaPlugin construction, server or plugin lifecycle. */
public final class DogServerCore {
 private final File folder;private final ZipFile jar;
 public DogServerCore(File f,ZipFile j){folder=f;jar=j;}
 public File getDataFolder(){return folder;}
 public InputStream getResource(String name){try{return jar.getInputStream(jar.getEntry(name));}catch(Exception e){throw new RuntimeException(e);}}
 public Logger getLogger(){return Logger.getLogger("B57C-synthetic");}
}
