package com.aprism.loader.remap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

//GitHub@AprismLab | AprismLab@StarsailsClover
class ClassSuperResolverTest {

    interface Root {
    }

    interface Sub extends Root {
    }

    static class Base implements Sub {
    }

    static class Child extends Base {
    }

    private static String internalName(Class<?> type) {
        return type.getName().replace('.', '/');
    }

    @Test
    void resourceBackedResolverReadsSuperclassesAndInterfaces() {
        ClassSuperResolver resolver = ClassSuperResolver.fromClassLoaders(
                ClassSuperResolverTest.class.getClassLoader());
        String child = internalName(Child.class);
        String base = internalName(Base.class);
        String sub = internalName(Sub.class);
        String root = internalName(Root.class);

        assertEquals(base, resolver.superName(child));
        assertEquals(List.of(), resolver.interfaces(child));
        assertEquals(List.of(sub), resolver.interfaces(base));
        assertEquals(List.of(root), resolver.interfaces(sub));

        List<String> hierarchy = resolver.hierarchy(child);
        assertTrue(hierarchy.contains(base));
        assertTrue(hierarchy.contains(sub));
        assertTrue(hierarchy.contains(root));
        assertFalse(hierarchy.contains(child));
        assertTrue(hierarchy.indexOf(base) < hierarchy.indexOf(sub),
                "superclasses should precede interface ancestors");
        assertTrue(hierarchy.indexOf(sub) < hierarchy.indexOf(root),
                "superinterfaces should follow their subinterface");
    }

    @Test
    void hierarchyOfInterfaceIncludesSuperinterfaces() {
        ClassSuperResolver resolver = ClassSuperResolver.fromClassLoaders(
                ClassSuperResolverTest.class.getClassLoader());
        List<String> hierarchy = resolver.hierarchy(internalName(Sub.class));
        assertTrue(hierarchy.contains(internalName(Root.class)));
        assertFalse(hierarchy.contains(internalName(Sub.class)));
    }

    @Test
    void unknownClassFailsClosed() {
        ClassSuperResolver resolver = ClassSuperResolver.fromClassLoaders(
                ClassSuperResolverTest.class.getClassLoader());
        assertEquals(List.of(), resolver.hierarchy("no/such/RuntimeClass"));
    }
}