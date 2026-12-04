import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.commons.*;

/** Version-locked surgical rebuild of our own Core, preserving unrelated class bytes. */
public final class BuildCore {
    static final Map<String,String> LANGUAGE=new TreeMap<>();
    static String languageKey(String group,String method,String text) {
        try {String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))).substring(0,12);
            String key=group+"."+method.replaceAll("[^A-Za-z0-9_-]","_")+"-"+hash;LANGUAGE.put(key,text.replace('§','&'));return key;
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    static boolean chinese(String s){return s.codePoints().anyMatch(c->c>=0x3400&&c<=0x9fff);}
    static byte[] editable(byte[] data,String group) {
        ClassNode n=read(data);String service="cn/dogserver/core/EditableMessages";
        for(MethodNode m:n.methods) {
            if(m.name.equals("<clinit>"))continue;
            for(AbstractInsnNode ins:m.instructions.toArray()) {
                if(ins instanceof LdcInsnNode ldc && ldc.cst instanceof String s && chinese(s)) {
                    String key=languageKey(group,m.name,s);InsnList x=new InsnList();x.add(new LdcInsnNode(key));x.add(new MethodInsnNode(Opcodes.INVOKESTATIC,service,"text","(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",false));m.instructions.insert(ins,x);
                } else if(ins instanceof InvokeDynamicInsnNode call && call.bsm.getOwner().equals("java/lang/invoke/StringConcatFactory") && call.bsmArgs.length>0 && call.bsmArgs[0] instanceof String recipe && chinese(recipe)) {
                    StringBuilder template=new StringBuilder();int dynamic=0,constant=1;
                    for(char c:recipe.toCharArray()) {if(c==1)template.append('{').append(dynamic++).append('}');else if(c==2)template.append(call.bsmArgs[constant++]);else template.append(c);}
                    String text=template.toString(),key=languageKey(group,m.name,text);Type[] types=Type.getArgumentTypes(call.desc);if(types.length!=dynamic)throw new IllegalStateException("Concat arguments changed");
                    int[] slots=new int[types.length];for(int i=0;i<types.length;i++){slots[i]=m.maxLocals;m.maxLocals+=types[i].getSize();}
                    InsnList x=new InsnList();for(int i=types.length-1;i>=0;i--)x.add(new VarInsnNode(types[i].getOpcode(Opcodes.ISTORE),slots[i]));
                    x.add(new LdcInsnNode(key));x.add(new LdcInsnNode(text));x.add(new LdcInsnNode(types.length));x.add(new TypeInsnNode(Opcodes.ANEWARRAY,"java/lang/Object"));
                    for(int i=0;i<types.length;i++) {
                        x.add(new InsnNode(Opcodes.DUP));x.add(new LdcInsnNode(i));x.add(new VarInsnNode(types[i].getOpcode(Opcodes.ILOAD),slots[i]));
                        String wrapper=switch(types[i].getSort()){case Type.BOOLEAN->"Boolean";case Type.BYTE->"Byte";case Type.CHAR->"Character";case Type.SHORT->"Short";case Type.INT->"Integer";case Type.FLOAT->"Float";case Type.LONG->"Long";case Type.DOUBLE->"Double";default->null;};
                        if(wrapper!=null)x.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"java/lang/"+wrapper,"valueOf","("+types[i].getDescriptor()+")Ljava/lang/"+wrapper+";",false));
                        x.add(new InsnNode(Opcodes.AASTORE));
                    }
                    x.add(new MethodInsnNode(Opcodes.INVOKESTATIC,service,"format","(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;",false));m.instructions.insertBefore(ins,x);m.instructions.remove(ins);
                }
            }
        }
        return write(n);
    }
    static final String CORE="cn/dogserver/core/DogServerCore",ACTIVITIES="cn/dogcoin/activities/DogActivities";
    static final String OLD="cn/dogserver/core/modules/SeasonTaskModule",NEW="cn/dogserver/core/modules/StockMarketModule";
    static ClassNode read(byte[] b){ClassNode n=new ClassNode();new ClassReader(b).accept(n,0);return n;}
    static byte[] write(ClassNode n){
        ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS){
            protected String getCommonSuperClass(String a,String b){try{return super.getCommonSuperClass(a,b);}catch(LinkageError|TypeNotPresentException ex){return "java/lang/Object";}}
        };n.accept(w);return w.toByteArray();
    }
    static AbstractInsnNode prev(AbstractInsnNode n){do{n=n.getPrevious();}while(n!=null&&n.getOpcode()<0);return n;}
    static AbstractInsnNode next(AbstractInsnNode n){do{n=n.getNext();}while(n!=null&&n.getOpcode()<0);return n;}
    static void range(MethodNode m,AbstractInsnNode start,AbstractInsnNode endExclusive){
        Set<AbstractInsnNode> removed=new HashSet<>();for(AbstractInsnNode n=start;n!=endExclusive;){if(n==null)throw new IllegalStateException("Unbounded deletion");AbstractInsnNode after=n.getNext();removed.add(n);m.instructions.remove(n);n=after;}
        m.tryCatchBlocks.removeIf(t->removed.contains(t.start)||removed.contains(t.end)||removed.contains(t.handler));
        if(m.localVariables!=null)m.localVariables.removeIf(v->removed.contains(v.start)||removed.contains(v.end));
    }
    static void strings(ClassNode n,Map<String,String> values){
        for(MethodNode m:n.methods){
            for(AbstractInsnNode ins:m.instructions.toArray()){
                if(ins instanceof LdcInsnNode ldc&&ldc.cst instanceof String s){if(values.containsKey(s))ldc.cst=values.get(s);else if(s.contains("SeasonTaskModule"))ldc.cst=s.replace("SeasonTaskModule","StockMarketModule");}
                if(ins instanceof LookupSwitchInsnNode sw){
                    for(var pair:values.entrySet()){int at=sw.keys.indexOf(pair.getKey().hashCode());if(at>=0)sw.keys.set(at,pair.getValue().hashCode());}
                    TreeMap<Integer,LabelNode> sorted=new TreeMap<>();for(int i=0;i<sw.keys.size();i++)if(sorted.put(sw.keys.get(i),sw.labels.get(i))!=null)throw new IllegalStateException("String switch hash collision");sw.keys=new ArrayList<>(sorted.keySet());sw.labels=new ArrayList<>(sorted.values());
                }
            }
        }
    }
    static void array(MethodVisitor mv,List<String> values){mv.visitLdcInsn(values.size());mv.visitTypeInsn(Opcodes.ANEWARRAY,"java/lang/String");for(int i=0;i<values.size();i++){mv.visitInsn(Opcodes.DUP);mv.visitLdcInsn(i);mv.visitLdcInsn(values.get(i));mv.visitInsn(Opcodes.AASTORE);}}
    static byte[] core(byte[] data){
        ClassNode original=read(data),n=new ClassNode();original.accept(new ClassRemapper(n,new SimpleRemapper(OLD,NEW)));
        List<String> commands=new ArrayList<>();MethodNode cl=n.methods.stream().filter(m->m.name.equals("<clinit>")).findFirst().orElseThrow();
        for(AbstractInsnNode ins:cl.instructions)if(ins instanceof LdcInsnNode ldc&&ldc.cst instanceof String s)commands.add(s.equals("dogmission")?"stock":s);
        if(!commands.contains("stock")||!commands.contains("daily")||commands.size()<30)throw new IllegalStateException("Unknown Core command initializer");
        cl.instructions.clear();cl.tryCatchBlocks.clear();if(cl.localVariables!=null)cl.localVariables.clear();
        cl.visitMethodInsn(Opcodes.INVOKESTATIC,CORE,"legacyCommandModules","()Ljava/util/Map;",false);cl.visitFieldInsn(Opcodes.PUTSTATIC,CORE,"LEGACY_COMMAND_MODULES","Ljava/util/Map;");array(cl,commands);cl.visitMethodInsn(Opcodes.INVOKESTATIC,"java/util/List","of","([Ljava/lang/Object;)Ljava/util/List;",true);cl.visitFieldInsn(Opcodes.PUTSTATIC,CORE,"BOUND_COMMANDS","Ljava/util/List;");cl.visitInsn(Opcodes.RETURN);
        n.fields.removeIf(f->f.name.equals("careerProgressSink"));n.methods.removeIf(m->m.name.equals("setCareerProgressSink"));
        MethodNode report=n.methods.stream().filter(m->m.name.equals("reportCareerProgress")).findFirst().orElseThrow();
        report.instructions.clear();report.tryCatchBlocks.clear();if(report.localVariables!=null)report.localVariables.clear();
        report.visitVarInsn(Opcodes.ALOAD,0);for(int i=1;i<=4;i++)report.visitVarInsn(Opcodes.ALOAD,i);report.visitVarInsn(Opcodes.ILOAD,5);report.visitVarInsn(Opcodes.LLOAD,6);
        report.visitMethodInsn(Opcodes.INVOKESTATIC,"cn/dogserver/stock/ProgressBridge","report","(L"+CORE+";Lorg/bukkit/plugin/Plugin;Lorg/bukkit/entity/Player;Ljava/lang/String;Ljava/lang/String;IJ)V",false);report.visitInsn(Opcodes.RETURN);
        MethodNode register=n.methods.stream().filter(m->m.name.equals("registerModules")).findFirst().orElseThrow();
        for(AbstractInsnNode ins:register.instructions.toArray())if(ins.getOpcode()==Opcodes.RETURN){
            InsnList add=new InsnList();add.add(new VarInsnNode(Opcodes.ALOAD,0));add.add(new FieldInsnNode(Opcodes.GETFIELD,CORE,"modules","Lcn/dogserver/core/ModuleRegistry;"));add.add(new VarInsnNode(Opcodes.ALOAD,0));add.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"cn/dogserver/daily/Integration","register","(Lcn/dogserver/core/ModuleRegistry;L"+CORE+";)V",false));register.instructions.insertBefore(ins,add);
        }
        MethodNode command=n.methods.stream().filter(m->m.name.equals("dispatchCommand")).findFirst().orElseThrow();
        InsnList add=new InsnList();LabelNode skip=new LabelNode();add.add(new VarInsnNode(Opcodes.ALOAD,2));add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,"org/bukkit/command/Command","getName","()Ljava/lang/String;",false));add.add(new LdcInsnNode("daily"));add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,"java/lang/String","equalsIgnoreCase","(Ljava/lang/String;)Z",false));add.add(new JumpInsnNode(Opcodes.IFEQ,skip));add.add(new VarInsnNode(Opcodes.ALOAD,0));add.add(new VarInsnNode(Opcodes.ALOAD,1));add.add(new VarInsnNode(Opcodes.ALOAD,4));add.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"cn/dogserver/core/modules/DailyQuestsModule","route","(L"+CORE+";Lorg/bukkit/command/CommandSender;[Ljava/lang/String;)Z",false));add.add(new InsnNode(Opcodes.IRETURN));add.add(skip);command.instructions.insert(add);
        strings(n,Map.of("dogmission","stock","season-tasks","stock-market"));return write(n);
    }
    static byte[] bounty(byte[] data){
        ClassNode n=read(data);int count=0;
        for(MethodNode m:n.methods)for(AbstractInsnNode ins:m.instructions.toArray())if(ins instanceof LdcInsnNode ldc&&ldc.cst.equals("season-tasks")){
            AbstractInsnNode start=prev(prev(ins));if(start.getOpcode()!=Opcodes.ALOAD)throw new IllegalStateException("Unknown bounty hook start");
            AbstractInsnNode cursor=ins;JumpInsnNode guard=null;for(int i=0;i<15&&cursor!=null;i++,cursor=next(cursor))if(cursor instanceof JumpInsnNode jump&&jump.getOpcode()==Opcodes.IFEQ){guard=jump;break;}
            if(guard==null)throw new IllegalStateException("Unknown bounty hook guard");range(m,start,guard.label);count++;
        }
        if(count!=2)throw new IllegalStateException("Expected two bounty hooks, got "+count);return write(n);
    }
    static byte[] activities(byte[] data){
        ClassNode n=read(data);n.fields.removeIf(f->f.name.equals("dailyProfessions"));int removed=0,branches=0;
        for(MethodNode m:n.methods){
            if(m.name.equals("<init>")){
                for(AbstractInsnNode ins:m.instructions.toArray())if(ins instanceof LdcInsnNode ldc&&ldc.cst.equals("tasks")){
                    AbstractInsnNode end=ins;while(!(end instanceof MethodInsnNode call&&call.owner.equals("java/util/Map")&&call.name.equals("of")))end=end.getNext();
                    range(m,ins,end);MethodInsnNode map=(MethodInsnNode)end;map.desc="(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/Map;";
                    InsnList pairs=new InsnList();for(String s:List.of("codes","state.yml","players","state.yml"))pairs.add(new LdcInsnNode(s));m.instructions.insertBefore(end,pairs);break;
                }
            }
            if(m.name.equals("onDisable")){m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();m.visitInsn(Opcodes.RETURN);continue;}
            if(m.name.equals("onEnable"))for(AbstractInsnNode ins:m.instructions.toArray())if(ins instanceof TypeInsnNode t&&t.getOpcode()==Opcodes.NEW&&t.desc.equals("cn/dogcoin/activities/CareerService")){
                AbstractInsnNode start=prev(ins),end=ins;while(!(end instanceof MethodInsnNode call&&call.name.equals("registerEvents")))end=end.getNext();range(m,start,end.getNext());removed++;break;
            }
            if(m.name.equals("onCommand")||m.name.equals("onTabComplete"))for(AbstractInsnNode ins:m.instructions.toArray())if(ins instanceof LdcInsnNode ldc&&ldc.cst.equals("daily")){
                AbstractInsnNode start=prev(prev(ins)),cursor=next(ins);while(!(cursor instanceof JumpInsnNode))cursor=next(cursor);JumpInsnNode guard=(JumpInsnNode)cursor;if(guard.getOpcode()!=Opcodes.IFEQ)throw new IllegalStateException("Career branch changed");range(m,start,guard.label);branches++;break;
            }
        }
        if(removed!=1||branches!=2)throw new IllegalStateException("Career removal mismatch "+removed+"/"+branches);return write(n);
    }
    static byte[] dependency(byte[] data){ClassNode n=read(data);strings(n,Map.of("season-tasks","stock-market"));
        MethodNode m=n.methods.stream().filter(method->method.name.equals("required")).findFirst().orElseThrow();
        InsnList prefix=new InsnList();LabelNode skip=new LabelNode();prefix.add(new LdcInsnNode("daily-tasks"));prefix.add(new VarInsnNode(Opcodes.ALOAD,0));prefix.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,"java/lang/String","equals","(Ljava/lang/Object;)Z",false));prefix.add(new JumpInsnNode(Opcodes.IFEQ,skip));prefix.add(new LdcInsnNode("Vault"));prefix.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"java/util/List","of","(Ljava/lang/Object;)Ljava/util/List;",true));prefix.add(new InsnNode(Opcodes.ARETURN));prefix.add(skip);m.instructions.insert(prefix);return write(n);}
    static byte[] cage(byte[] data){ClassNode n=read(data);int found=0;for(MethodNode m:n.methods)for(AbstractInsnNode ins:m.instructions){
        if(ins instanceof MethodInsnNode call&&call.owner.equals("cn/dogserver/buyback/ShulkerBuyback")&&call.name.equals("openHeld")){call.name="openAll";found++;}
        if(ins instanceof LdcInsnNode ldc&&ldc.cst instanceof String s&&s.equals("出售手持潜影盒内物品"))ldc.cst="一键出售，包含背包和所有潜影盒";
    }if(found!=1)throw new IllegalStateException("Bedrock sell entry changed");return write(n);}
    static byte[] menu(byte[] data){ClassNode n=read(data);MethodNode m=n.methods.stream().filter(method->method.name.equals("loadMenuPages")).findFirst().orElseThrow();InsnList start=new InsnList();start.add(new VarInsnNode(Opcodes.ALOAD,0));start.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,"com/fluxcraft/MiaoMenu/MiaoMenu","owner","()Lcn/dogserver/core/DogServerCore;",false));start.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"cn/dogserver/stock/MenuLinks","upgrade","(Lcn/dogserver/core/DogServerCore;)V",false));m.instructions.insert(start);return write(n);}
    static byte[] oldContent(byte[] data,boolean migration){ClassNode n=read(data);int changes=0;
        for(MethodNode m:n.methods)for(AbstractInsnNode ins:m.instructions.toArray())if(ins instanceof LdcInsnNode ldc&&ldc.cst instanceof String s){
            if(migration&&(s.equals("features.activities.tasks")||s.equals("features.activities.daily-professions.professions"))){
                AbstractInsnNode end=ins;while(!(end instanceof MethodInsnNode call&&call.name.equals("moveContent")))end=end.getNext();range(m,prev(ins),end.getNext());changes++;
            }else if(!migration&&m.name.equals("contentFiles")&&s.equals("tasks")){
                AbstractInsnNode end=ins;while(!(end instanceof MethodInsnNode call&&call.owner.equals("java/util/Map")&&call.name.equals("of")))end=end.getNext();range(m,ins,end);((MethodInsnNode)end).desc="()Ljava/util/Map;";changes++;
            }
        }
        if(changes!=(migration?2:1))throw new IllegalStateException("Old content mapping changed");return write(n);
    }
    static byte[] backup(byte[] data) {
        ClassNode n=read(data);String owner=n.name,opts="cn/dogserver/backup/BackupOptions";
        n.methods.removeIf(m->m.name.equals("cleanupOldBackups"));
        int before=0,lp=0;
        for(MethodNode m:n.methods) {
            for(AbstractInsnNode ins:m.instructions.toArray()) {
                if(ins instanceof MethodInsnNode c && c.owner.equals(owner) && c.name.equals("migratePathConfiguration")) {
                    m.instructions.remove(prev(ins));m.instructions.remove(ins);
                }
                if(m.name.equals("enable") && ins instanceof InvokeDynamicInsnNode call && Arrays.stream(call.bsmArgs).anyMatch(a->a instanceof Handle h&&h.getOwner().equals(owner)&&h.getName().equals("recoverCompletedParts"))) {
                    AbstractInsnNode end=next(ins);
                    if(!(end instanceof MethodInsnNode c)||!c.name.equals("submit"))throw new IllegalStateException("Legacy recovery hook changed");
                    range(m,prev(prev(ins)),end.getNext());
                }
                if(ins instanceof MethodInsnNode c && c.owner.equals("java/nio/file/Files") && c.name.equals("deleteIfExists") && List.of("cleanupOldInventoryBackups","cleanupOldServerLogs","deleteEmptyDirectories").contains(m.name)) {
                    InsnList x=new InsnList();x.add(new VarInsnNode(Opcodes.ALOAD,0));x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL,owner,"getConfig","()Lorg/bukkit/configuration/file/YamlConfiguration;",false));x.add(new VarInsnNode(Opcodes.ALOAD,0));x.add(new FieldInsnNode(Opcodes.GETFIELD,owner,"rootSnapshot","Ljava/nio/file/Path;"));m.instructions.insertBefore(ins,x);
                    c.owner=opts;c.name="deleteDataFile";c.desc="(Ljava/nio/file/Path;Lorg/bukkit/configuration/file/YamlConfiguration;Ljava/nio/file/Path;)Z";
                }
                if(ins instanceof MethodInsnNode c && c.owner.equals(owner) && c.name.equals("cleanupOldBackups")) {
                    m.instructions.remove(prev(ins));m.instructions.remove(ins);
                }
                if(ins instanceof MethodInsnNode c && c.owner.equals("cn/dogserver/backup/BackupRetention") && c.name.equals("before")) {
                    AbstractInsnNode start=ins;
                    for(int i=0;i<11;i++)start=prev(start);
                    // Version-locked argument sequence: folder, config max, config cleanup flag.
                    if(!(start instanceof VarInsnNode v)||v.getOpcode()!=Opcodes.ALOAD)throw new IllegalStateException("Backup retention arguments changed");
                    AbstractInsnNode jump=next(next(next(ins)));
                    if(!(jump instanceof JumpInsnNode guard)||guard.getOpcode()!=Opcodes.IFLE)throw new IllegalStateException("Backup prune branch changed");
                    range(m,start,guard.label);before++;
                }
                if(m.name.equals("scheduleCleanup") && ins instanceof LdcInsnNode l && (l.cst.equals("retention-days")||l.cst.equals("max-backups"))) {
                    AbstractInsnNode start=prev(prev(ins)),end=next(next(ins));
                    if(!(end instanceof MethodInsnNode))throw new IllegalStateException("Retention read changed");
                    range(m,start,end);m.instructions.set(end,new InsnNode(Opcodes.ICONST_0));
                }
                if(m.name.equals("onCommand") && ins instanceof MethodInsnNode c && c.name.equals("isPluginEnabled")) {
                    AbstractInsnNode arg=prev(ins);
                    if(arg instanceof LdcInsnNode l && l.cst.equals("LuckPerms")) {
                        InsnList x=new InsnList();x.add(new VarInsnNode(Opcodes.ALOAD,0));x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL,owner,"getConfig","()Lorg/bukkit/configuration/file/YamlConfiguration;",false));x.add(new MethodInsnNode(Opcodes.INVOKESTATIC,opts,"lpEnabled","(ZLorg/bukkit/configuration/file/YamlConfiguration;)Z",false));m.instructions.insert(ins,x);lp++;
                    }
                }
                if(ins instanceof LdcInsnNode l && l.cst.equals("luckperms-export-wait-seconds"))l.cst="luckperms.wait-seconds";
            }
            if(m.name.equals("createBackupFromRoot")) {
                m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();
                InsnList x=new InsnList();
                x.add(new VarInsnNode(Opcodes.ALOAD,0));x.add(new FieldInsnNode(Opcodes.GETFIELD,"cn/dogserver/core/AbstractModule","plugin","Lcn/dogserver/core/DogServerCore;"));
                x.add(new VarInsnNode(Opcodes.ALOAD,0));x.add(new MethodInsnNode(Opcodes.INVOKESPECIAL,owner,"getConfig","()Lorg/bukkit/configuration/file/YamlConfiguration;",false));x.add(new VarInsnNode(Opcodes.ALOAD,3));x.add(new VarInsnNode(Opcodes.ALOAD,1));x.add(new VarInsnNode(Opcodes.ALOAD,2));
                x.add(new MethodInsnNode(Opcodes.INVOKESTATIC,opts,"runArchive","(Lcn/dogserver/core/DogServerCore;Lorg/bukkit/configuration/file/YamlConfiguration;Ljava/nio/file/Path;Lorg/bukkit/command/CommandSender;Ljava/lang/String;)V",false));
                x.add(new VarInsnNode(Opcodes.ALOAD,0));x.add(new FieldInsnNode(Opcodes.GETFIELD,owner,"running","Ljava/util/concurrent/atomic/AtomicBoolean;"));x.add(new InsnNode(Opcodes.ICONST_0));x.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,"java/util/concurrent/atomic/AtomicBoolean","set","(Z)V",false));x.add(new InsnNode(Opcodes.RETURN));m.instructions.insert(x);
            }
        }
        if(before!=1||lp!=1)throw new IllegalStateException("Backup patch mismatch "+before+"/"+lp);
        // Remove private legacy helpers not reachable from the surviving entry points,
        // including method references stored in lambda bootstrap handles.
        Set<String> live=new HashSet<>();for(MethodNode m:n.methods)if((m.access&Opcodes.ACC_PRIVATE)==0||m.name.equals("<clinit>"))live.add(m.name+m.desc);
        boolean changed;do{changed=false;for(MethodNode m:n.methods)if(live.contains(m.name+m.desc))for(AbstractInsnNode ins:m.instructions) {
            if(ins instanceof MethodInsnNode c&&c.owner.equals(owner))changed|=live.add(c.name+c.desc);
            if(ins instanceof InvokeDynamicInsnNode call)for(Object a:call.bsmArgs)if(a instanceof Handle h&&h.getOwner().equals(owner))changed|=live.add(h.getName()+h.getDesc());
        }}while(changed);
        List<String> removed=n.methods.stream().filter(m->!live.contains(m.name+m.desc)).map(m->m.name).toList();
        n.methods.removeIf(m->!live.contains(m.name+m.desc));System.out.println("BACKUP_UNUSED_METHODS_REMOVED "+removed);
        Set<String> readFields=new HashSet<>();for(MethodNode m:n.methods)for(AbstractInsnNode ins:m.instructions)if(ins instanceof FieldInsnNode f&&f.owner.equals(owner)&&(f.getOpcode()==Opcodes.GETFIELD||f.getOpcode()==Opcodes.GETSTATIC))readFields.add(f.name);
        Set<String> unusedFields=new HashSet<>();for(FieldNode f:n.fields)if((f.access&Opcodes.ACC_PRIVATE)!=0&&!readFields.contains(f.name))unusedFields.add(f.name);
        for(MethodNode m:n.methods)if(m.name.equals("<init>")||m.name.equals("<clinit>"))for(AbstractInsnNode ins:m.instructions.toArray())if(ins instanceof FieldInsnNode f&&f.owner.equals(owner)&&unusedFields.contains(f.name)) {
            AbstractInsnNode start=ins;int count=f.getOpcode()==Opcodes.PUTSTATIC?2:4;for(int i=0;i<count;i++)start=prev(start);
            range(m,start,ins.getNext());
        }
        n.fields.removeIf(f->unusedFields.contains(f.name));
        return write(n);
    }
    static byte[] clockGuard(byte[] data) {
        ClassNode n=read(data);int methods=0;
        for(MethodNode m:n.methods)if(m.name.equals("enable") || m.name.equals("disable")) {
            methods++;
            InsnList code=new InsnList();code.add(new VarInsnNode(Opcodes.ALOAD,0));
            code.add(new FieldInsnNode(Opcodes.GETFIELD,"cn/dogserver/core/AbstractModule","plugin","Lcn/dogserver/core/DogServerCore;"));
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC,"cn/dogserver/core/compat/MenuClockUseGuard",m.name.equals("enable")?"start":"stop","(Lcn/dogserver/core/DogServerCore;)V",false));
            m.instructions.insert(code);
        }
        if(methods!=2)throw new IllegalStateException("Menu clock lifecycle changed");
        return write(n);
    }
    public static void main(String[] args)throws Exception{
        Path input=Path.of(args[0]),classes=Path.of(args[1]),overlay=Path.of(args[2]),output=Path.of(args[3]);
        Map<String,byte[]> entries=new LinkedHashMap<>();try(ZipInputStream z=new ZipInputStream(Files.newInputStream(input))){ZipEntry e;while((e=z.getNextEntry())!=null)if(!e.isDirectory())entries.put(e.getName(),z.readAllBytes());}
        entries.put(CORE+".class",core(entries.get(CORE+".class")));
        entries.put("cn/dogserver/backup/DogServerBackup.class",backup(entries.get("cn/dogserver/backup/DogServerBackup.class")));
        entries.remove("cn/dogserver/backup/BackupRetention.class");
        entries.put("cn/dogserver/core/modules/BountyMarketModule.class",bounty(entries.get("cn/dogserver/core/modules/BountyMarketModule.class")));
        entries.put(ACTIVITIES+".class",activities(entries.get(ACTIVITIES+".class")));
        entries.put("cn/dogserver/core/OptionalDependencies.class",dependency(entries.get("cn/dogserver/core/OptionalDependencies.class")));
        entries.put("cn/dogserver/core/modules/MenuClockModule.class",clockGuard(entries.get("cn/dogserver/core/modules/MenuClockModule.class")));
        entries.put("cn/dogserver/experience/CageShop.class",cage(entries.get("cn/dogserver/experience/CageShop.class")));
        entries.put("com/fluxcraft/MiaoMenu/MiaoMenu.class",menu(entries.get("com/fluxcraft/MiaoMenu/MiaoMenu.class")));
        for(String path:List.of("cn/dogserver/core/features/FeatureService.class","cn/dogserver/core/migration/LayoutMigration.class"))entries.put(path,oldContent(entries.get(path),path.contains("LayoutMigration")));
        entries.keySet().removeIf(name->name.startsWith(OLD)||name.startsWith("cn/dogcoin/activities/DailyProfessionService")||name.startsWith("cn/dogcoin/activities/BlockStamp")||name.equals("cn/dogserver/core/modules/DailyTaskService.class")||name.startsWith("cn/dogcoin/activities/Career")||name.startsWith("cn/dogserver/buyback/ShulkerBuyback"));
        try(var files=Files.walk(classes)){for(Path p:files.filter(Files::isRegularFile).toList())if(p.toString().endsWith(".class"))entries.put(classes.relativize(p).toString().replace('\\','/'),Files.readAllBytes(p));}
        try(var files=Files.walk(overlay)){for(Path p:files.filter(Files::isRegularFile).toList())entries.put(overlay.relativize(p).toString().replace('\\','/'),Files.readAllBytes(p));}
        Map<String,String> groups=Map.of("cn/dogserver/backup/","backup","cn/dogserver/core/modules/DailyQuestsModule","daily-tasks","cn/dogserver/core/modules/StockMarketModule","stock-market","cn/dogserver/stock/ChartMaps","stock-market","cn/dogserver/buyback/ShulkerBuyback","buyback","cn/dogserver/shopform/BedrockEconomyShopForm","shop","cn/dogserver/experience/CageShop","shop");
        for(String name:new ArrayList<>(entries.keySet()))if(name.endsWith(".class"))for(var group:groups.entrySet())if(name.startsWith(group.getKey())){entries.put(name,editable(entries.get(name),group.getValue()));break;}
        List<String> catalogue=new ArrayList<>();for(var item:LANGUAGE.entrySet())catalogue.add(Base64.getEncoder().encodeToString(item.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8))+"\t"+Base64.getEncoder().encodeToString(item.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Files.write(output.getParent().resolve("language-catalogue.tsv"),catalogue,java.nio.charset.StandardCharsets.UTF_8);
        Files.createDirectories(output.getParent());try(ZipOutputStream z=new ZipOutputStream(Files.newOutputStream(output))){for(var entry:entries.entrySet()){z.putNextEntry(new ZipEntry(entry.getKey()));z.write(entry.getValue());z.closeEntry();}}
        System.out.println("CORE_CANDIDATE_BUILT "+output+" entries="+entries.size());
    }
}
