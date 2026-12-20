package app.mimi.player;

import android.util.JsonReader;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** Write the existing on-disk JSON format without a second catalog-sized String and byte array. */
final class LibraryJson {
    private LibraryJson() {}

    static JSONObject read(InputStream input) throws IOException, org.json.JSONException {
        android.os.Trace.beginSection("mimi:io:json");
        try (JsonReader reader =
                new JsonReader(
                        new BufferedReader(
                                new InputStreamReader(input, StandardCharsets.UTF_8), 32768))) {
            Object root = readValue(reader, new HashMap<>(), new HashMap<>());
            if (!(root instanceof JSONObject result) || result.optJSONArray("projects") == null)
                throw new IOException("Invalid library root");
            return result;
        } finally {
            android.os.Trace.endSection();
        }
    }

    private static String share(String value, Map<String, String> pool, int limit) {
        String existing = pool.get(value);
        if (existing != null) return existing;
        if (pool.size() < limit) pool.put(value, value);
        return value;
    }

    private static Object readValue(
            JsonReader reader, Map<String, String> keys, Map<String, String> values)
            throws IOException, org.json.JSONException {
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                JSONObject object = new JSONObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = share(reader.nextName(), keys, 256);
                    object.put(name, readValue(reader, keys, values));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                JSONArray array = new JSONArray();
                reader.beginArray();
                while (reader.hasNext()) array.put(readValue(reader, keys, values));
                reader.endArray();
                yield array;
            }
            case STRING -> {
                String string = reader.nextString();
                yield string.length() < 256 ? share(string, values, 512) : string;
            }
            case NUMBER -> {
                String token = reader.nextString();
                try {
                    long number = Long.parseLong(token);
                    if (number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE)
                        yield (int) number;
                    yield number;
                } catch (NumberFormatException fractional) {
                    yield Double.parseDouble(token);
                }
            }
            case BOOLEAN -> reader.nextBoolean();
            case NULL -> {
                reader.nextNull();
                yield JSONObject.NULL;
            }
            default -> throw new IOException("Unexpected token in library");
        };
    }

    static void write(JSONObject library, OutputStream output) throws IOException {
        JsonWriter writer =
                new JsonWriter(
                        new BufferedWriter(
                                new OutputStreamWriter(output, StandardCharsets.UTF_8), 32768));
        android.os.Trace.beginSection("mimi:io:json");
        try {
            value(writer, library);
            writer.flush();
        } finally {
            android.os.Trace.endSection();
        }
    }

    private static void value(JsonWriter writer, Object value) throws IOException {
        if (value == null || value == JSONObject.NULL) writer.nullValue();
        else if (value instanceof JSONObject obj) {
            writer.beginObject();
            for (Iterator<String> keys = obj.keys(); keys.hasNext(); ) {
                String k = keys.next();
                writer.name(k);
                value(writer, obj.opt(k));
            }
            writer.endObject();
        } else if (value instanceof JSONArray array) {
            writer.beginArray();
            for (int i = 0; i < array.length(); i++) value(writer, array.opt(i));
            writer.endArray();
        } else if (value instanceof Boolean b) writer.value(b);
        else if (value instanceof Number number) writer.value(number);
        else writer.value(value.toString());
    }
}
