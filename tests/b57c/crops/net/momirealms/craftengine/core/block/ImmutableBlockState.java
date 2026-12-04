package net.momirealms.craftengine.core.block;import java.util.*;import net.momirealms.craftengine.core.registry.Holder;import net.momirealms.craftengine.core.util.Key;import net.momirealms.craftengine.core.block.property.Property;
public final class ImmutableBlockState{public final String id;public final Map<String,Comparable> props;
public ImmutableBlockState(String id,Map<String,Comparable> p){this.id=id;props=p;}
public Holder owner(){return ()->(BlockDefinition)()->new Key(id.split(":")[0],id.split(":")[1]);}
public Property getProperty(String n){return props.containsKey(n)?new Property(n):null;}
public Comparable get(Property p){return props.get(p.name());}}
