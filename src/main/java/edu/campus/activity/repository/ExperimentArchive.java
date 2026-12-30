package edu.campus.activity.repository;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ExperimentArchive {
    public enum File { GEOFENCE, PERMISSIONS, STATE, BEFORE, AFTER }

    // These generated reports contain simple, unquoted fields only.
    public List<Map<String, String>> read(File file) throws IOException {
        String path = "/experiments/" + file.name().toLowerCase(java.util.Locale.ROOT) + ".csv";
        try (var stream = ExperimentArchive.class.getResourceAsStream(path)) {
            if (stream == null) throw new IOException("Missing archive " + path);
            var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            String header = reader.readLine();
            if (header == null) throw new IOException("Empty archive " + path);
            String[] fields = header.split(",");
            List<Map<String, String>> rows = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                String[] cells = line.split(",", -1);
                if (cells.length != fields.length || line.contains("\"")) throw new IOException("Invalid row in " + path);
                Map<String, String> row = new HashMap<>();
                for (int i = 0; i < fields.length; i++) row.put(fields[i], cells[i]);
                rows.add(row);
            }
            return rows;
        }
    }
}
