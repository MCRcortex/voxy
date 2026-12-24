package me.cortex.voxy.commonImpl;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import me.cortex.voxy.common.world.WorldEngine;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public class WorldIdentifier {
    private static final ResourceKey<DimensionType> NULL_DIM_KEY = ResourceKey.create(Registries.DIMENSION_TYPE, Identifier.parse("voxy:null_dimension_id"));

    public final ResourceKey<Level> key;
    public final ResourceKey<DimensionType> dimension;//Maybe?
    private final transient long hashCode;
    @Nullable transient WeakReference<WorldEngine> cachedEngineObject;

    public WorldIdentifier(@NotNull ResourceKey<Level> key, @Nullable ResourceKey<DimensionType> dimension) {
        if (key == null) {
            throw new IllegalStateException("Key cannot be null");
        }
        dimension = dimension==null?NULL_DIM_KEY:dimension;
        this.key = key;
        this.dimension = dimension;
        this.hashCode = mixStafford13(registryKeyHashCode(key))^mixStafford13(registryKeyHashCode(dimension));
    }

    @Override
    public int hashCode() {
        return (int) this.hashCode;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof WorldIdentifier other) {
            return other.hashCode == this.hashCode &&
                    equal(other.key, this.key) &&//other.key.equals(this.key) &&
                    equal(other.dimension, this.dimension)//other.dimension.equals(this.dimension)
                    ;
        }
        return false;
    }

    private static <T> boolean equal(ResourceKey<T> a, ResourceKey<T> b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.registry().equals(b.registry()) && a.identifier().equals(b.identifier());
    }

    //Quick access utility method to get or create a world object in the current instance
    public WorldEngine getOrCreateEngine() {
        return getOrCreateEngine(false);
    }

    public WorldEngine getOrCreateEngine(boolean allowNull) {
        var instance = VoxyCommon.getInstance();
        if (instance == null) {
            this.cachedEngineObject = null;
            return null;
        }
        var engine = instance.getOrCreate(this);
        if (allowNull&&engine==null) {
            throw new IllegalStateException("Engine null on creation");
        }
        return engine;
    }

    public WorldEngine getNullable() {
        var instance = VoxyCommon.getInstance();
        if (instance == null) {
            this.cachedEngineObject = null;
            return null;
        }
        return instance.getNullable(this);
    }

    public static WorldIdentifier of(Level level) {
        //Gets or makes an identifier for world
        if (level == null) {
            return null;
        }
        return ((IWorldGetIdentifier)level).voxy$getIdentifier();
    }

    //Common utility function to get or create a world engine
    public static WorldEngine ofEngine(Level level) {
        var id = of(level);
        if (id == null) {
            return null;
        }
        return id.getOrCreateEngine();
    }

    public static WorldEngine ofEngineNullable(Level level) {
        var id = of(level);
        if (id == null) {
            return null;
        }
        return id.getNullable();
    }

    public static long mixStafford13(long seed) {
        seed += 918759875987111L;
        seed = (seed ^ seed >>> 30) * -4658895280553007687L;
        seed = (seed ^ seed >>> 27) * -7723592293110705685L;
        return seed ^ seed >>> 31;
    }

    public long getLongHash() {
        return this.hashCode;
    }

    private static long registryKeyHashCode(ResourceKey<?> key) {
        var A = key.registry();
        var B = key.identifier();
        int a = A==null?0:A.hashCode();
        int b = B==null?0:B.hashCode();
        return (Integer.toUnsignedLong(a)<<32)|Integer.toUnsignedLong(b);
    }


    private static String bytesToHex(byte[] hash) {
        StringBuilder hexString = new StringBuilder(2 * hash.length);
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) {
                hexString.append('0');
            }
            hexString.append(hex);
        }
        return hexString.toString();
    }

    public String getWorldId() {
        return getWorldId(this);
    }

    private static String idToFSString(Identifier id) {
        return id.toShortString().replaceAll(":","_").replaceAll("/",".").replaceAll("\\\\",".");
    }

    public String getDim() {
        return idToFSString(this.dimension.identifier());
    }

    public String getKey() {
        return idToFSString(this.key.identifier());
    }

    public static String getWorldId(WorldIdentifier identifier) {
        return identifier.getDim()+File.separator+identifier.getKey();
    }

    @Override
    public String toString() {
        return "WorldIdentifier[" + this.key.identifier().toString() + ", " + this.dimension.identifier().toString() + ']';
    }


    public static class GsonAdapter extends TypeAdapter<WorldIdentifier> {
        public static final GsonAdapter INSTANCE = new GsonAdapter();

        private GsonAdapter(){}

        @Override
        public void write(JsonWriter writer, WorldIdentifier identifier) throws IOException {
            writer.beginObject();

            writer.name("key");
            writer.value(identifier.key.identifier().toString());

            writer.name("dimension");
            writer.value(identifier.dimension.identifier().toString());

            writer.endObject();
        }


        private static final Gson GSON = new Gson();
        @Override
        public WorldIdentifier read(JsonReader reader) throws IOException {
            var obj = GSON.getAdapter(JsonElement.class).read(reader).getAsJsonObject();

            var sKey = obj.getAsJsonPrimitive("key").getAsString();
            var sDim = obj.getAsJsonPrimitive("dimension").getAsString();

            var key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(sKey));
            var dim = ResourceKey.create(Registries.DIMENSION_TYPE, Identifier.parse(sDim));
            return new WorldIdentifier(key, dim);
        }
    }
}
