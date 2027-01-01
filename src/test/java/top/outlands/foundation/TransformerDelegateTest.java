package top.outlands.foundation;

import org.junit.jupiter.api.Test;
import top.outlands.foundation.boot.TransformerHolder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class TransformerDelegateTest {

    @Test
    void transformerCanBeRegisteredDuringTransformation() {
        TransformerHolder holder = new TransformerHolder();
        TransformerDelegate.fillTransformerHolder(holder);
        TransformerDelegate.registerTransformer((name, transformedName, bytes) -> {
            TransformerDelegate.registerTransformer((n, t, b) -> b);
            return bytes;
        });

        assertDoesNotThrow(() -> holder.runTransformersFunction.apply("a", "a", new byte[0]));
    }
}
