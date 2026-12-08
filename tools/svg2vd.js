// usage: node svg2vd.js <svg> <out.xml>  — Material Symbols(viewBox 0 -960 960 960) SVG → Android vector drawable
const fs = require("fs");
const [, , src, out] = process.argv;
const d = fs.readFileSync(src, "utf8").match(/ d="([^"]+)"/)[1];
fs.writeFileSync(out, `<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="960"
    android:viewportHeight="960"
    android:tint="#FF000000">
    <group android:translateY="960">
        <path
            android:fillColor="@android:color/white"
            android:pathData="${d}" />
    </group>
</vector>
`);
