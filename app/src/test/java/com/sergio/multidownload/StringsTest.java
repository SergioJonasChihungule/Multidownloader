package com.sergio.multidownload;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

/** Os textos em portugues (values-pt) e em ingles (values) tem as
 *  mesmas chaves, os mesmos %1$s e listas do mesmo tamanho. */
public class StringsTest {
    private static final Pattern PLACEHOLDER =
            Pattern.compile("%(?:\\d+\\$)?[sd%]");

    @Test
    public void bothLanguagesMatch() throws Exception {
        Map<String, String> english = read("values");
        assertTrue(english.size() > 300);
        assertEquals(english.toString(), read("values-pt").toString());
    }

    private static Map<String, String> read(String folder)
            throws Exception {
        Map<String, String> shapes = new TreeMap<>();
        File[] files = new File("src/main/res/" + folder).listFiles(
                (dir, name) -> name.startsWith("strings"));
        for (File file : files) {
            NodeList all = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(file)
                    .getDocumentElement().getChildNodes();
            for (int i = 0; i < all.getLength(); i++) {
                Node node = all.item(i);
                if (!(node instanceof Element)) continue;
                shapes.put(((Element) node).getAttribute("name"),
                        shape((Element) node));
            }
        }
        return shapes;
    }

    private static String shape(Element element) {
        NodeList items = element.getElementsByTagName("item");
        StringBuilder shape = new StringBuilder(
                element.getTagName() + items.getLength());
        java.util.List<String> marks = new java.util.ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(element.getTextContent());
        while (matcher.find()) marks.add(matcher.group());
        java.util.Collections.sort(marks);
        return shape.append(marks).toString();
    }
}
