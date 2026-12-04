package cn.dogserver.core.chunks;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
public final class ChunkCrashTest {
 private static int checks;
 static final String ID="synthetic-worlds-only";
 static final String DIM="survival_world";
 static final long NOW=2_000_000_000_000L;
 static ChunkIndex.Key key(int n){return new ChunkIndex.Key(DIM,n,n);}
 static Connection connection(ChunkIndex index) throws Exception {
  var f=ChunkIndex.class.getDeclaredField("db");f.setAccessible(true);return (Connection)f.get(index);
 }
 static void copy(Path src,Path dst,boolean database,boolean wal,boolean shm) throws Exception {
  Files.createDirectories(dst);
  try(var files=Files.list(src)) {
   for(Path p:files.toList()) {
    String n=p.getFileName().toString();
    if((n.equals("chunks.sqlite")&&!database)||(n.endsWith("-wal")&&!wal)||(n.endsWith("-shm")&&!shm)||n.startsWith("preview"))continue;
    if(Files.isRegularFile(p))Files.copy(p,dst.resolve(n));
   }
  }
 }
 static boolean open(Path p) throws Exception {
  try(var db=new ChunkIndex(p,ID)) {
   int listed=db.scan(NOW,List.of(DIM)).listed();
   System.out.println("ACCEPTED "+p.getFileName()+" listed="+listed+" gap="+db.hasGap());db.finish(true);return true;
  } catch(SQLException|java.io.IOException e){System.out.println("BLOCKED "+p.getFileName()+" "+e.getClass().getSimpleName()+": "+e.getMessage());return false;}
 }
 public static void main(String[] args) throws Exception {
  Path root=Path.of(args[0]);if(args.length==1)Files.createDirectories(root);
  if(args.length>1) {
   var fence=new TrackingFence(root);fence.begin();
   var db=new ChunkIndex(root,ID);long old=NOW-ChunkIndex.QUIET_AGE_MS-1;
   db.flush(Map.of(key(10),new ChunkIndex.Change(old,old,1,false),key(11),new ChunkIndex.Change(old,old,1,true),key(12),new ChunkIndex.Change(old,old,1,false)));
   Connection c=connection(db);
   for(String pragma:List.of("journal_mode","synchronous"))try(var s=c.createStatement();var row=s.executeQuery("PRAGMA "+pragma)){row.next();System.out.println(pragma+"="+row.getString(1));}
   Map<ChunkIndex.Key,ChunkIndex.Change> buffered=Map.of(key(10),new ChunkIndex.Change(0,0,0,true));
   c.setAutoCommit(false);try(var s=c.createStatement()){s.executeUpdate("UPDATE chunks SET protected=1 WHERE x=12 AND z=12");}
   System.out.println("HALT committed protection x=11; memory-only protection x=10; uncommitted SQL protection x=12; buffered="+buffered.size());
   System.out.flush();Runtime.getRuntime().halt(73);return;
  }
  root=Files.createTempDirectory(root,"run-");
  Path crashed=root.resolve("crashed-process");
  var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),"-cp",System.getProperty("java.class.path"),ChunkCrashTest.class.getName(),crashed.toString(),"child")
   .redirectErrorStream(true).redirectOutput(root.resolve("child.log").toFile()).start();
  if(!process.waitFor(25,TimeUnit.SECONDS)){process.destroyForcibly();throw new AssertionError("Synthetic child timed out");}
  if(process.exitValue()!=73)throw new AssertionError("Child exit="+process.exitValue());
  System.out.println("CHILD_EXIT=73 gap_flag="+Files.exists(crashed.resolve("gap.flag"))+" wal_bytes="+Files.size(crashed.resolve("chunks.sqlite-wal")));
  String childLog=Files.readString(root.resolve("child.log"));
  check(childLog.contains("journal_mode=wal") && childLog.contains("synchronous=2"), "worker actually uses WAL and FULL");
  byte[] originalWal=Files.readAllBytes(crashed.resolve("chunks.sqlite-wal"));
  check(originalWal.length>0 && Files.exists(crashed.resolve("gap.flag")), "crash retains committed WAL and external fence");
  Path view=root.resolve("read-copy");copy(crashed,view,true,true,true);
  var cfg=new org.sqlite.SQLiteConfig();cfg.setReadOnly(true);
  try(var c=new org.sqlite.JDBC().connect("jdbc:sqlite:"+view.resolve("chunks.sqlite"),cfg.toProperties());var s=c.createStatement();var rows=s.executeQuery("SELECT x,protected FROM chunks ORDER BY x")) {
   Map<Integer,Integer> recovered=new HashMap<>();
   while(rows.next()){recovered.put(rows.getInt(1),rows.getInt(2));System.out.println("RECOVERED x="+rows.getInt(1)+" protected="+rows.getInt(2));}
   check(recovered.equals(Map.of(10,0,11,1,12,0)), "committed protection survives, memory buffer and uncommitted SQL do not");
  }
  Path reopen=root.resolve("reopen-copy");copy(crashed,reopen,true,true,true);
  try{new TrackingFence(reopen).begin();throw new AssertionError("Crash fence admitted startup");}catch(FileAlreadyExistsException expected){System.out.println("BLOCKED restart by durable gap.flag");}
  if(open(reopen))throw new AssertionError("Dirty epoch scan accepted");
  Path missingWal=root.resolve("missing-wal");copy(crashed,missingWal,true,false,false);
  try{new TrackingFence(missingWal).begin();throw new AssertionError("Missing WAL admitted startup");}catch(FileAlreadyExistsException expected){System.out.println("BLOCKED missing WAL by gap.flag before SQLite open");}
  Path missingShm=root.resolve("missing-shm");copy(crashed,missingShm,true,true,false);
  try(var c=new org.sqlite.JDBC().connect("jdbc:sqlite:"+missingShm.resolve("chunks.sqlite"),cfg.toProperties());var s=c.createStatement();var row=s.executeQuery("SELECT protected FROM chunks WHERE x=11 AND z=11")) {
   check(row.next() && row.getInt(1)==1, "SHM can be rebuilt on a recovery copy without losing committed WAL");
  }
  try{new TrackingFence(missingShm).begin();throw new AssertionError("Missing SHM recovery admitted app startup");}catch(FileAlreadyExistsException expected){checks++;}
  Path clean=root.resolve("clean-reference");var fence=new TrackingFence(clean);fence.begin();
  try(var db=new ChunkIndex(clean,ID)){long old=NOW-ChunkIndex.QUIET_AGE_MS-1;db.flush(Map.of(key(10),new ChunkIndex.Change(old,old,1,false)));if(db.scan(NOW,List.of(DIM)).listed()!=1)throw new AssertionError();db.finish(true);}fence.finish();
  Path missing=root.resolve("missing-database");copy(clean,missing,false,false,false);boolean missingAccepted;
  try{new TrackingFence(missing).begin();missingAccepted=open(missing);}catch(java.io.IOException e){System.out.println("BLOCKED missing database at fence: "+e);missingAccepted=false;}
  Path empty=root.resolve("empty-database");copy(clean,empty,false,false,false);Files.write(empty.resolve("chunks.sqlite"),new byte[0]);boolean emptyAccepted=open(empty);
  Path epoch=root.resolve("missing-epoch");copy(clean,epoch,true,false,false);
  try(var c=new org.sqlite.JDBC().connect("jdbc:sqlite:"+epoch.resolve("chunks.sqlite"),new Properties());var s=c.createStatement()){s.executeUpdate("DROP TABLE epoch");}
  boolean epochAccepted=open(epoch);
  Path chunks=root.resolve("missing-chunks");copy(clean,chunks,true,false,false);
  try(var c=new org.sqlite.JDBC().connect("jdbc:sqlite:"+chunks.resolve("chunks.sqlite"),new Properties());var s=c.createStatement()){s.executeUpdate("DROP TABLE chunks");}
  boolean chunksAccepted=open(chunks);
  Path corrupt=root.resolve("corrupt-database");copy(clean,corrupt,false,false,false);Files.writeString(corrupt.resolve("chunks.sqlite"),"not a sqlite database");boolean corruptAccepted=open(corrupt);
  Path missingEpochRow=root.resolve("missing-epoch-row");copy(clean,missingEpochRow,true,false,false);
  try(var c=new org.sqlite.JDBC().connect("jdbc:sqlite:"+missingEpochRow.resolve("chunks.sqlite"),new Properties());var s=c.createStatement()){s.executeUpdate("DELETE FROM epoch");}
  check(!open(missingEpochRow), "missing epoch row must not be replaced");
  Path truncated=root.resolve("truncated-database");copy(clean,truncated,false,false,false);
  Files.write(truncated.resolve("chunks.sqlite"),Arrays.copyOf(Files.readAllBytes(clean.resolve("chunks.sqlite")),100));
  check(!open(truncated), "truncated database is rejected");
  check(!missingAccepted, "known missing database must not become a fresh empty index");
  check(!emptyAccepted, "zero-byte existing database is rejected");
  check(!epochAccepted, "missing epoch table must not reauthorize old candidates");
  check(!chunksAccepted, "missing chunk table must not be recreated");
  check(!corruptAccepted, "corrupt database is rejected");
  check(Arrays.equals(originalWal,Files.readAllBytes(crashed.resolve("chunks.sqlite-wal"))), "original crash WAL is preserved unchanged");
  Path legacy=root.resolve("valid-pre-marker-index");Files.createDirectories(legacy);Files.copy(clean.resolve("chunks.sqlite"),legacy.resolve("chunks.sqlite"));
  check(open(legacy), "healthy pre-marker index remains compatible after full validation");
  check(Files.isRegularFile(legacy.resolve(TrackingFence.INITIALIZED)), "validated older index receives durable initialization evidence");
  Path preMarkerMissing=root.resolve("pre-marker-missing-database");Files.createDirectories(preMarkerMissing);
  try{new TrackingFence(preMarkerMissing).begin();throw new AssertionError("Existing empty tracking directory admitted startup");}catch(java.io.IOException expected){checks++;}
  check(!Files.exists(preMarkerMissing.resolve("chunks.sqlite")) && Files.exists(preMarkerMissing.resolve("gap.flag")), "pre-marker missing database does not get silently initialized");
  Path disabledMissing=root.resolve("disabled-missing-database");copy(clean,disabledMissing,false,false,false);
  new TrackingFence(disabledMissing).recordDisabledRun();
  check(Files.exists(disabledMissing.resolve("gap.flag")), "disabled run also latches a missing initialized index");
  ChunkRecoveryEntryTest.run(root.resolve("entry-cases"));
  System.out.println("Chunk crash regression OK checks="+checks+" evidence="+root);
 }
 private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
}