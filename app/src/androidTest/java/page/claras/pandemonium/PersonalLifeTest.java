package page.claras.pandemonium;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.util.Base64;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class PersonalLifeTest {
    @Test public void onlyExactFirstPartyDestinationOpensNativeScreen() {
        assertTrue(MainActivity.isPersonalLifeDestination(Uri.parse("https://claras.page/personal-life/")));
        for (String value : new String[]{
            "http://claras.page/personal-life/", "https://claras.page.invalid/personal-life/",
            "https://name@claras.page/personal-life/", "https://claras.page:444/personal-life/",
            "https://claras.page/personal-life/scale", "https://claras.page/personal-life/?x=1",
            "https://claras.page/personal-life/#test", "https://claras.page/%70ersonal-life/"
        }) {
            assertFalse(value, MainActivity.isPersonalLifeDestination(Uri.parse(value)));
        }
    }

    @Test public void pngProofUsesDecodedMimeRatherThanContentProviderName() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Uri fixture = CaptureProvider.create(context);
        Bitmap bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888);
        try {
            try (OutputStream output = context.getContentResolver().openOutputStream(fixture)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
            assertEquals("image/jpeg", context.getContentResolver().getType(fixture));
            JSONObject image = PersonalLifePhoto.read(context.getContentResolver(), fixture);
            assertEquals("image/png", image.getString("mimeType"));
            byte[] data = Base64.decode(image.getString("dataBase64"), Base64.DEFAULT);
            assertTrue(data.length <= PersonalLifePhoto.MAX_BYTES);
            assertEquals(137, data[0] & 255);
        } finally {
            bitmap.recycle();
            CaptureProvider.file(context, fixture).delete();
        }
    }

    @Test public void readsExactlyTheAllowedBoundAndRefusesAboveIt() throws Exception {
        assertArrayEquals(new byte[8], PersonalLifePhoto.readBounded(new ByteArrayInputStream(new byte[8]), 8));
        try {
            PersonalLifePhoto.readBounded(new ByteArrayInputStream(new byte[9]), 8);
            fail("Oversized input accepted");
        } catch (IOException expected) { }
    }
    @Test public void apiRequiresMatchingProtocolAndRequestAndRetainsOnlyErrorCategory() throws Exception {
        JSONObject response = new JSONObject().put("jsonrpc", "2.0").put("protocolVersion", 1).put("id", "request")
            .put("result", new JSONObject().put("completed", true));
        assertTrue(PersonalLifeApi.readResult(json(response), "request").getBoolean("completed"));
        try {
            PersonalLifeApi.readResult(json(response), "other");
            fail("Mismatched ID accepted");
        } catch (IOException expected) { }
        try {
            PersonalLifeApi.readResult(json(response.put("protocolVersion", 2)), "request");
            fail("Unsupported protocol accepted");
        } catch (IOException expected) { }
        response.put("protocolVersion", 1).put("error", new JSONObject().put("message", "private fixture")
            .put("data", new JSONObject().put("status", 422)));
        try {
            PersonalLifeApi.readResult(json(response), "request");
            fail("Error response accepted as success");
        } catch (PersonalLifeApi.Error expected) {
            assertEquals(422, expected.status);
            assertNull(expected.getMessage());
        }
    }

    private static ByteArrayInputStream json(JSONObject body) {
        return new ByteArrayInputStream(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
