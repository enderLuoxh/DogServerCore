// Compiled only in the isolated archive regression; never bundled or pushed as a binary.
using System;
using System.IO;
using System.Text;
class FakeSevenZip {
   static int Main(string[] args) {
      Console.OutputEncoding = new UTF8Encoding(false);
      string dir = AppDomain.CurrentDomain.BaseDirectory;
      string mode = File.ReadAllText(Path.Combine(dir,"scenario.txt")).Trim();
      string password = Console.In.ReadToEnd();
      Console.WriteLine("fixture stage="+args[0]+" mode="+mode);
      Console.WriteLine(password);
      string part=Array.Find(args,arg=>arg.EndsWith(".part",StringComparison.Ordinal));
      if(mode=="disappears") {
         if(args[0]!="a") throw new InvalidOperationException("warning path must not run verification");
         if(args[0]=="a") File.Delete(Path.Combine(Environment.CurrentDirectory,"world","disappears.jfr.tmp"));
         string[] quoted=Array.ConvertAll(args, arg=>"\"" + arg.Replace("\"","\\\"") + "\"");
         var start=new System.Diagnostics.ProcessStartInfo(Path.Combine(dir,"7z.exe"),String.Join(" ",quoted));
         start.UseShellExecute=false;
         using(var real=System.Diagnostics.Process.Start(start)) { real.WaitForExit(); return real.ExitCode; }
      }
      if(args[0]=="a") {
         if(mode=="cleanup") { Directory.CreateDirectory(part);File.WriteAllText(Path.Combine(part,"locked-child"),"fixture");return 2; }
         File.WriteAllText(part,"not a real archive - test fixture only");
         return mode=="compress2"?2:0;
      }
      return mode=="verify1"?1:2;
   }
}
