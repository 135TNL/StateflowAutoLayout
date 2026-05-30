import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DotToXml {

    private static final double PT_TO_PX     = 96.0 / 72.0;
    private static final double INCH_TO_PX    = 96.0;
    private static final double JUNCTION_R    = 7.0;
    private static final double PAD_X         = 20.0;
    private static final double PAD_Y         = 20.0;
    private static final double STATE_ARROW_TIP_INSET = 0.0;
    private static final double JUNCTION_ARROW_TIP_INSET = 0.0;

    private static final double LABEL_CHAR_W    = 7.2;
    private static final double LABEL_LINE_H    = 16.0;
    private static final double LABEL_PAD_X     = 6.0;
    private static final double LABEL_PAD_Y     = 4.0;
    private static final double LABEL_CLEARANCE = 8.0;
    private static final double LINE_CLEARANCE     = 10.0;
    private static final double MIDPOINT_CLEARANCE = 10.0;
    private static final double LABEL_LABEL_GAP    = 10.0;
    private static final double LABEL_SEARCH_STEP   = 18.0;
    private static final int LABEL_SEARCH_RINGS     = 12;
    private static final double PARALLEL_EDGE_GAP = 18.0;
    private static final double LABEL_TO_LINE_CLEARANCE = 1.0;

    private static final Pattern RE_BB        = Pattern.compile("\\bbb\\s*=\\s*\"[0-9.]+,[0-9.]+,([0-9.]+),([0-9.]+)\"");
    private static final Pattern RE_EDGE      = Pattern.compile("^\\s*(\\w+)\\s*->\\s*(\\w+)\\s*(\\[.*?\\])?\\s*;?\\s*$");
    private static final Pattern RE_NODE      = Pattern.compile("^\\s*(\\w+)\\s*(\\[.*?\\])\\s*;?\\s*$");
    private static final Pattern RE_ATTR      = Pattern.compile("(\\w+)\\s*=\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|[^\\s,\\]]+)");
    private static final Pattern RE_POS_PARTS = Pattern.compile("[+-]?[0-9]*\\.?[0-9]+");

    public static void applyLayout(File dotLayoutFile, File chartXmlFile) throws Exception {
        String dotText = new String(Files.readAllBytes(dotLayoutFile.toPath()));
        process(dotText, chartXmlFile.getAbsolutePath(), chartXmlFile.getAbsolutePath());
    }

    private static String collapseBrackets(String text) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (char c : text.toCharArray()) {
            if (c == '[') depth++;
            else if (c == ']') depth--;
            if ((c == '\n' || c == '\r' || c == '\t') && depth > 0)
                sb.append(' ');
            else
                sb.append(c);
        }
        return sb.toString();
    }

    private static Map<String, String> parseAttrBlock(String text) {
        Map<String, String> attrs = new HashMap<>();
        Matcher m = RE_ATTR.matcher(text.strip().replaceAll("^\\[|\\]$", ""));
        while (m.find()) {
            String key = m.group(1);
            String val = m.group(2).replaceAll("^\"|\"$", "").strip();
            attrs.put(key, val);
        }
        return attrs;
    }

    private static double[] parseXY(String s) {
        Matcher m = RE_POS_PARTS.matcher(s);
        List<Double> list = new ArrayList<>();
        while (m.find()) list.add(Double.parseDouble(m.group()));
        return list.size() >= 2 ? new double[]{list.get(0), list.get(1)} : new double[]{0, 0};
    }

    private static EdgeGeometry parseEdgeGeometry(String s) {
    List<double[]> pts = new ArrayList<>();
    double[] srcAnchor = null;
    double[] dstAnchor = null;

    if (s == null || s.isBlank()) {
        return new EdgeGeometry(null, null, pts);
    }

    String[] tokens = s.trim().split("\\s+");
    for (String token : tokens) {
        String item = token.trim();
        if (item.isEmpty()) {
            continue;
        }

        String[] parts = item.split(",");
        if (parts.length < 2) {
            continue;
        }

        try {
            if (item.startsWith("s,")) {
                if (parts.length >= 3) {
                    srcAnchor = new double[]{Double.parseDouble(parts[1]), Double.parseDouble(parts[2])};
                }
                continue;
            }
            if (item.startsWith("e,")) {
                if (parts.length >= 3) {
                    dstAnchor = new double[]{Double.parseDouble(parts[1]), Double.parseDouble(parts[2])};
                }
                continue;
            }

            pts.add(new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1])});
        } catch (NumberFormatException ignored) {
        }
    }

    return new EdgeGeometry(srcAnchor, dstAnchor, pts);
}

    private static List<double[]> parseEdgePos(String s) {
    return parseEdgeGeometry(s).controlPtsPt;
    }

    private static DotParseResult parseDot(String dotText) {
        double[] bb = {1000, 800};
        Matcher mbb = RE_BB.matcher(dotText);
        if (mbb.find())
            bb = new double[]{Double.parseDouble(mbb.group(1)), Double.parseDouble(mbb.group(2))};

        String collapsed = collapseBrackets(dotText);
        Map<String, Map<String, String>> nodes = new HashMap<>();
        List<DotEdge> edges = new ArrayList<>();
        Set<String> GRAPH_KW = new HashSet<>(Arrays.asList("graph", "digraph", "subgraph", "node", "edge"));

        for (String line : collapsed.split("\n")) {
            String trim = line.strip();
            if (trim.isEmpty() || trim.startsWith("/") || trim.startsWith("#")) continue;

            Matcher em = RE_EDGE.matcher(line);
            if (em.find()) {
                String src = em.group(1);
                String dst = em.group(2);
                Map<String, String> attr = parseAttrBlock(em.group(3) == null ? "" : em.group(3));
                edges.add(new DotEdge(src, dst, attr));
                continue;
            }

            Matcher nm = RE_NODE.matcher(line);
            if (nm.find()) {
                String name = nm.group(1);
                if (GRAPH_KW.contains(name)) continue;
                Map<String, String> attr = parseAttrBlock(nm.group(2));
                nodes.put(name, attr);
            }
        }
        return new DotParseResult(bb, nodes, edges);
    }

    private static XmlCatalog loadAndCatalogXml(String path) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        Document doc = dbf.newDocumentBuilder().parse(new File(path));
        doc.getDocumentElement().normalize();

        Element root = doc.getDocumentElement();
        Element children = getChildren(root);

        Map<String, Element> states = new HashMap<>();
        Map<String, Element> junctions = new HashMap<>();
        List<Element> transitions = new ArrayList<>();
        Map<String, String> label2ssid = new HashMap<>();
        Map<String, Element> ssid2elem = new HashMap<>();

        NodeList all = children.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            String tag = e.getTagName();
            String ssid = e.getAttribute("SSID");
            if (!ssid.isEmpty()) ssid2elem.put(ssid, e);

            if (tag.equals("state")) {
                states.put(ssid, e);
                String fl = xmlLabelFirstLine(e).toLowerCase();
                if (!fl.isEmpty()) label2ssid.put(fl, ssid);
            } else if (tag.equals("junction")) {
                junctions.put(ssid, e);
            } else if (tag.equals("transition")) {
                transitions.add(e);
            }
        }
        return new XmlCatalog(doc, root, states, junctions, transitions, label2ssid, ssid2elem);
    }

    private static Element getChildren(Element root) {
        NodeList nl = root.getElementsByTagName("Children");
        if (nl.getLength() == 0) throw new RuntimeException("Missing <Children>");
        return (Element) nl.item(0);
    }

    private static String xmlLabelFirstLine(Element elem) {
        Element p = findP(elem, "labelString");
        if (p == null || p.getTextContent() == null) return "";
        return p.getTextContent().strip().split("\n")[0].strip();
    }

    private static DotMapping buildMapping(DotParseResult dot, XmlCatalog xml) {
    Map<String, String> dot2ssid = new HashMap<>();
    Set<String> initialNodes = new HashSet<>();
    List<String> warnings = new ArrayList<>();

    // 1. 映射 state 和 initial point
    for (String name : dot.nodes.keySet()) {
        Map<String, String> attr = dot.nodes.get(name);
        String shape = attr.getOrDefault("shape", "box");
        if (shape.equals("point")) {
            initialNodes.add(name);
            dot2ssid.put(name, null);
            continue;
        }
        if (!shape.equals("circle")) {
            String fl = dotLabelFirstLine(attr).toLowerCase();
            String ssid = xml.label2ssid.get(fl);
            dot2ssid.put(name, ssid);
        }
    }

    // 2. 🔥 强制名字映射：J6 → 6, J14→14, J32→32, J20→20, J21→21
    for (String nodeName : dot.nodes.keySet()) {
        Map<String, String> attr = dot.nodes.get(nodeName);
        if (!"circle".equals(attr.get("shape"))) continue;

        if (nodeName.startsWith("J")) {
            try {
                String num = nodeName.substring(1);
                if (xml.junctions.containsKey(num)) {
                    dot2ssid.put(nodeName, num);
                }
            } catch (Exception ignored) {}
        }
    }

    // 3. 剩下的 junction 用拓扑兜底
    Map<String, Set<String>> xmlJuncNbrs = new HashMap<>();
    for (String jss : xml.junctions.keySet()) {
        xmlJuncNbrs.put(jss, xmlJunctionNeighbors(jss, xml.transitions, xml.ssid2elem));
    }

    List<String> dotJunctions = new ArrayList<>();
    for (String n : dot.nodes.keySet()) {
        if (dot.nodes.get(n).getOrDefault("shape", "").equals("circle")
                && !dot2ssid.containsKey(n)) {
            dotJunctions.add(n);
        }
    }

    Set<String> used = new HashSet<>(dot2ssid.values());
    for (String jname : dotJunctions) {
        Set<String> dotNbrNames = dotNeighbors(jname, dot.edges, dot.nodes);
        Set<String> dotNbrSsids = new HashSet<>();
        for (String dn : dotNbrNames) {
            String s = dot2ssid.get(dn);
            if (s != null) dotNbrSsids.add(s);
        }

        String best = null;
        int bestScore = -1;
        for (String jss : xml.junctions.keySet()) {
            if (used.contains(jss)) continue;
            Set<String> xn = xmlJuncNbrs.get(jss);
            int sc = (int) dotNbrSsids.stream().filter(xn::contains).count();
            if (sc > bestScore) {
                bestScore = sc;
                best = jss;
            }
        }
        if (best == null && !xml.junctions.isEmpty()) {
            for (String jss : xml.junctions.keySet()) {
                if (!used.contains(jss)) {
                    best = jss;
                    break;
                }
            }
        }
        if (best != null) {
            used.add(best);
            dot2ssid.put(jname, best);
        }
    }

    return new DotMapping(dot2ssid, initialNodes, warnings);
}

    private static String dotLabelFirstLine(Map<String, String> attr) {
        String raw = attr.getOrDefault("label", "")
                .replace("\\n", "\n").replace("\\l", "\n").replace("\\r", "\n");
        return raw.strip().split("\n")[0].strip();
    }

    private static Set<String> dotNeighbors(String name, List<DotEdge> edges, Map<String, Map<String, String>> nodes) {
        Set<String> nbrs = new HashSet<>();
        for (DotEdge e : edges) {
            String o = null;
            if (e.src.equals(name)) o = e.dst;
            else if (e.dst.equals(name)) o = e.src;
            if (o == null) continue;
            Map<String, String> a = nodes.get(o);
            if (a == null) continue;
            String sh = a.getOrDefault("shape", "box");
            if (!sh.equals("circle") && !sh.equals("point")) nbrs.add(o);
        }
        return nbrs;
    }

    private static Set<String> xmlJunctionNeighbors(String jssid, List<Element> transitions, Map<String, Element> ssid2elem) {
        Set<String> nbrs = new HashSet<>();
        for (Element t : transitions) {
            String src = getTransSSID(t, "src");
            String dst = getTransSSID(t, "dst");
            if (src != null && src.equals(jssid) && dst != null) {
                Element e = ssid2elem.get(dst);
                if (e != null && e.getTagName().equals("state")) nbrs.add(dst);
            }
            if (dst != null && dst.equals(jssid) && src != null) {
                Element e = ssid2elem.get(src);
                if (e != null && e.getTagName().equals("state")) nbrs.add(src);
            }
        }
        return nbrs;
    }

    private static String getTransSSID(Element t, String dir) {
        Element e = (Element) t.getElementsByTagName(dir).item(0);
        if (e == null) return null;
        Element p = findP(e, "SSID");
        return p == null ? null : p.getTextContent().strip();
    }

    private static class Mapper {
        double bbH, scale;

        Mapper(double h, double s) {
            bbH = h;
            scale = s;
        }

        double x(double xpt) {
            return xpt * scale + PAD_X;
        }

        double y(double ypt) {
            return (bbH - ypt) * scale + PAD_Y;
        }

        double inch(double v) {
            return v * INCH_TO_PX;
        }
    }

    private static void updateNodePositions(DotParseResult dot, XmlCatalog xml, DotMapping map, Mapper mapper) {
        for (String name : dot.nodes.keySet()) {
            Map<String, String> attr = dot.nodes.get(name);
            String ssid = map.dot2ssid.get(name);
            if (ssid == null) {
                continue;
            }

            Element elem = xml.ssid2elem.get(ssid);
            if (elem == null) {
                continue;
            }

            double[] pos = parseXY(attr.getOrDefault("pos", "0,0"));
            double cx = pos[0];
            double cy = pos[1];
            String shape = attr.getOrDefault("shape", "box");

            if (shape.equals("circle")) {
                double radiusPx = JUNCTION_R;
                String widthStr = attr.get("width");
                String heightStr = attr.get("height");
                try {
                    double widthIn = widthStr == null ? 0.0 : Double.parseDouble(widthStr);
                    double heightIn = heightStr == null ? 0.0 : Double.parseDouble(heightStr);
                    double diameterPx = mapper.inch(Math.max(widthIn, heightIn));
                    if (diameterPx > 0.0) {
                        radiusPx = diameterPx / 2.0;
                    }
                } catch (NumberFormatException ignored) {
                }

                setP(elem, "position", String.format("[%.2f %.2f %.2f]", mapper.x(cx), mapper.y(cy), radiusPx));
            } else {
                double w = Double.parseDouble(attr.getOrDefault("width", "1.5"));
                double h = Double.parseDouble(attr.getOrDefault("height", "0.5"));
                double wpx = mapper.inch(w);
                double hpx = mapper.inch(h);
                double l = mapper.x(cx) - wpx / 2.0;
                double t = mapper.y(cy) - hpx / 2.0;
                setP(elem, "position", String.format("[%.2f %.2f %.2f %.2f]", l, t, wpx, hpx));
            }
        }
    }

    private static void updateAllTransitions(DotParseResult dot, XmlCatalog xml, DotMapping map, Mapper mapper) {
        Map<String, List<Element>> tMap = buildTransitionMap(xml.transitions);
        List<Rect> blockedStateRects = collectStateRects(xml);
        List<Rect> occupiedLabelRects = new ArrayList<>();
        List<PendingTransition> pending = new ArrayList<>();
        int matched = 0;

        for (DotEdge edge : dot.edges) {
            String sname = edge.src;
            String dname = edge.dst;
            boolean isDefault = map.initialNodes.contains(sname);

            String srcSsid = isDefault ? null : map.dot2ssid.get(sname);
            String dstSsid = map.dot2ssid.get(dname);
            String dotLabel = getDotEdgeLabel(edge.attrs);

            String key = getTransitionKey(srcSsid, dstSsid);
            List<Element> candidates = tMap.getOrDefault(key, new ArrayList<>());

            Element chosen = null;
            for (Element c : candidates) {
                if (labelsMatch(dotLabel, getTransitionLabel(c))) {
                    chosen = c;
                    break;
                }
            }
            if (chosen == null && !candidates.isEmpty()) {
                chosen = candidates.get(0);
            }
            if (chosen == null) {
                continue;
            }

            Element srcElem = srcSsid == null ? null : xml.ssid2elem.get(srcSsid);
            Element dstElem = dstSsid == null ? null : xml.ssid2elem.get(dstSsid);

            pending.add(new PendingTransition(
                    chosen,
                    edge.attrs,
                    srcElem,
                    dstElem,
                    isDefault,
                    getLabelAnchor(edge.attrs, mapper)));
            matched++;
        }

        assignParallelOffsets(pending);

        pending.sort(Comparator
                .comparingDouble((PendingTransition p) -> p.labelAnchor[0])
                .thenComparingDouble(p -> p.labelAnchor[1]));

        List<Rect> finalLineRects = new ArrayList<>();
        for (PendingTransition p : pending) {
            p.layout = updateSingleTransitionGeometry(
                    p.transition,
                    p.attrs,
                    p.srcElem,
                    p.dstElem,
                    p.isDefault,
                    mapper,
                    blockedStateRects,
                    p.parallelOffset);

            if (p.layout != null && p.layout.effectivePts != null && !p.layout.effectivePts.isEmpty()) {
                finalLineRects.addAll(buildLineAvoidRects(p.layout.effectivePts, LABEL_TO_LINE_CLEARANCE));
            }
        }

        for (PendingTransition p : pending) {
            applyTransitionLabel(
                    p.transition,
                    p.attrs,
                    p.layout,
                    mapper,
                    blockedStateRects,
                    finalLineRects,
                    occupiedLabelRects,
                    p.parallelOffset,
                    buildLineAvoidRects(p.layout.effectivePts, LABEL_TO_LINE_CLEARANCE));
        }

        System.out.println("转移匹配完成：" + matched + "/" + dot.edges.size());
    }

    private static Map<String, List<Element>> buildTransitionMap(List<Element> transitions) {
        Map<String, List<Element>> map = new HashMap<>();
        for (Element t : transitions) {
            String src = getTransSSID(t, "src");
            String dst = getTransSSID(t, "dst");
            String key = getTransitionKey(src, dst);
            map.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
        }
        return map;
    }

    private static String getTransitionKey(String src, String dst) {
        return (src == null ? "NULL" : src) + "->" + (dst == null ? "NULL" : dst);
    }

    private static String getDotEdgeLabel(Map<String, String> attrs) {
    String raw = attrs.getOrDefault("xlabel", attrs.getOrDefault("label", ""))
            .replace("\\n", "\n")
            .strip();
    String[] lines = raw.split("\n");

    if (lines.length > 0 && lines[0].strip().matches("\\d+")) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < lines.length; i++) {
            sb.append(lines[i]);
            if (i < lines.length - 1) sb.append("\n");
        }
        raw = sb.toString().strip();
    }
    return raw;
}

    private static String getTransitionLabel(Element t) {
        Element p = findP(t, "labelString");
        return p == null ? "" : p.getTextContent().strip();
    }

    private static boolean labelsMatch(String dotLbl, String xmlLbl) {
        xmlLbl = xmlLbl.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .strip();
        dotLbl = dotLbl.strip();
        if (dotLbl.isEmpty() && xmlLbl.isEmpty()) return true;
        return dotLbl.equals(xmlLbl);
    }

    private static TransitionLayout updateSingleTransitionGeometry(Element t, Map<String, String> attrs, Element srcElem, Element dstElem,
                                                                  boolean isDefault, Mapper mapper, List<Rect> blockedStateRects,
                                                                  double parallelOffset) {
        String posStr = attrs.getOrDefault("pos", "");

        EdgeGeometry geometry = parseEdgeGeometry(posStr);
        List<double[]> ctrlPx = toPixelPoints(geometry.controlPtsPt, mapper);
        double[] srcAnchorPx = toPixelPoint(geometry.srcAnchorPt, mapper);
        double[] dstAnchorPx = toPixelPoint(geometry.dstAnchorPt, mapper);

        double[] srcGuide = findSourceGuidePoint(ctrlPx, srcElem, dstAnchorPx);
        double[] dstGuide = findDestinationGuidePoint(ctrlPx, dstElem, srcAnchorPx);

        if (srcGuide == null) {
            srcGuide = new double[]{0, 0};
        }
        if (dstGuide == null) {
            dstGuide = new double[]{0, 0};
        }

        String srcIntersection = null;
        String dstIntersection = null;
        List<double[]> effectivePts = new ArrayList<>();

        Element src = getOrCreateChild(t, "src");
        Element dst = getOrCreateChild(t, "dst");

        if (!isDefault && srcElem != null && dstElem != null) {
            double[][] pair = computeShortestBoundaryPair(srcElem, dstElem, parallelOffset);
            if (pair != null) {
                srcIntersection = computeIntersectionFromAnchor(
                        srcElem, pair[0][0], pair[0][1], pair[1][0], pair[1][1], true);
                dstIntersection = computeIntersectionFromAnchor(
                        dstElem, pair[1][0], pair[1][1], pair[0][0], pair[0][1], false);

                setP(src, "intersection", srcIntersection);
                setP(dst, "intersection", dstIntersection);

                effectivePts = buildStraightRoute(srcIntersection, dstIntersection);
            }
        }

        if (srcIntersection == null) {
            if (isDefault) {
                double[] p = srcAnchorPx != null ? srcAnchorPx : srcGuide;
                double[] guide = dstIntersection != null
                        ? parseIntersectionPoint(dstIntersection)
                        : dstGuide;
                srcIntersection = buildDefaultSourceIntersection(p, guide);
                setP(src, "intersection", srcIntersection);
            } else if (srcElem != null) {
                if (srcAnchorPx != null) {
                    srcIntersection = computeIntersectionFromAnchor(srcElem, srcAnchorPx[0], srcAnchorPx[1], srcGuide[0], srcGuide[1], true);
                } else {
                    srcIntersection = computeIntersection(srcElem, srcGuide[0], srcGuide[1], true);
                }
                setP(src, "intersection", srcIntersection);
            }
        }

        if (dstIntersection == null && dstElem != null) {
            if (dstAnchorPx != null) {
                dstIntersection = computeIntersectionFromAnchor(dstElem, dstAnchorPx[0], dstAnchorPx[1], dstGuide[0], dstGuide[1], false);
            } else {
                dstIntersection = computeIntersection(dstElem, dstGuide[0], dstGuide[1], false);
            }
            setP(dst, "intersection", dstIntersection);
        }

        if (effectivePts.isEmpty() && isDefault && srcIntersection != null && dstIntersection != null) {
            effectivePts = buildStraightRoute(srcIntersection, dstIntersection);
        }

        if (effectivePts.isEmpty()) {
            effectivePts = buildRoutedPoints(ctrlPx, srcElem, dstElem, srcIntersection, dstIntersection);
            if (effectivePts.isEmpty()) {
                effectivePts = new ArrayList<>(ctrlPx);
            }
        }

        double sx = !effectivePts.isEmpty() ? effectivePts.get(0)[0] : srcGuide[0];
        double sy = !effectivePts.isEmpty() ? effectivePts.get(0)[1] : srcGuide[1];
        double ex = !effectivePts.isEmpty() ? effectivePts.get(effectivePts.size() - 1)[0] : dstGuide[0];
        double ey = !effectivePts.isEmpty() ? effectivePts.get(effectivePts.size() - 1)[1] : dstGuide[1];

        double[] mid = pickMidPoint(effectivePts, blockedStateRects);
        setP(t, "midPoint", String.format("[%.2f %.2f]", mid[0], mid[1]));

        if (!effectivePts.isEmpty()) {
            List<Double> xs = new ArrayList<>();
            List<Double> ys = new ArrayList<>();
            for (double[] p : effectivePts) {
                xs.add(p[0]);
                ys.add(p[1]);
            }
            double minX = Collections.min(xs) - 2.4;
            double maxX = Collections.max(xs) + 2.4;
            double minY = Collections.min(ys) - 2.4;
            double maxY = Collections.max(ys) + 2.4;
            setP(t, "dataLimits", String.format("[%.2f %.2f %.2f %.2f]", minX, maxX, minY, maxY));
        }

        return new TransitionLayout(effectivePts, sx, sy, ex, ey);
    }

    private static void applyTransitionLabel(Element t, Map<String, String> attrs, TransitionLayout layout, Mapper mapper,
                                             List<Rect> blockedStateRects, List<Rect> finalLineRects,
                                             List<Rect> occupiedLabelRects, double parallelOffset,
                                             List<Rect> selfLineRects) {
        String lpStr = attrs.getOrDefault("xlp", attrs.getOrDefault("lp", ""));
        if (lpStr.isEmpty() || layout == null || layout.effectivePts == null || layout.effectivePts.isEmpty()) {
            return;
        }

        double[] lp = parseXY(lpStr);
        double centerX = mapper.x(lp[0]);
        double centerY = mapper.y(lp[1]);
        String lbl = getTransitionLabel(t);

        List<Rect> hardBlockedRects = new ArrayList<>();
        hardBlockedRects.addAll(blockedStateRects);

        for (Rect rect : finalLineRects) {
            if (!containsEquivalentRect(selfLineRects, rect, 0.5)) {
                hardBlockedRects.add(rect);
            }
        }

        hardBlockedRects.addAll(occupiedLabelRects);

        double[] labelBox = resolveLabelPosition(lbl, centerX, centerY, layout.effectivePts, hardBlockedRects, parallelOffset);
        setP(t, "labelPosition", String.format("[%.2f %.2f %.2f %.2f]",
                labelBox[0], labelBox[1], labelBox[2], labelBox[3]));

        occupiedLabelRects.add(Rect.fromLtwh(labelBox[0], labelBox[1], labelBox[2], labelBox[3]).expand(LABEL_LABEL_GAP));
    }

    private static boolean containsEquivalentRect(List<Rect> rects, Rect target, double tolerance) {
        for (Rect rect : rects) {
            if (Math.abs(rect.left - target.left) <= tolerance
                    && Math.abs(rect.top - target.top) <= tolerance
                    && Math.abs(rect.right - target.right) <= tolerance
                    && Math.abs(rect.bottom - target.bottom) <= tolerance) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsSameRect(List<Rect> rects, Rect target) {
        for (Rect rect : rects) {
            if (Math.abs(rect.left - target.left) < 1e-6
                    && Math.abs(rect.top - target.top) < 1e-6
                    && Math.abs(rect.right - target.right) < 1e-6
                    && Math.abs(rect.bottom - target.bottom) < 1e-6) {
                return true;
            }
        }
        return false;
    }

    private static double[] pickMidPoint(List<double[]> pts, List<Rect> blockedStateRects) {
    if (pts == null || pts.isEmpty()) {
        return new double[]{0, 0};
    }

    double[] mid = pointAtHalfLength(pts);
    if (!isPointInsideAnyRect(mid[0], mid[1], blockedStateRects)) {
        return mid;
    }

    int center = pts.size() / 2;
    for (int offset = 0; offset < pts.size(); offset++) {
        int left = center - offset;
        int right = center + offset;

        if (left >= 0) {
            double[] p = pts.get(left);
            if (!isPointInsideAnyRect(p[0], p[1], blockedStateRects)) {
                return p;
            }
        }

        if (right < pts.size()) {
            double[] p = pts.get(right);
            if (!isPointInsideAnyRect(p[0], p[1], blockedStateRects)) {
                return p;
            }
        }
    }

    return pushPointOutsideRects(mid[0], mid[1], blockedStateRects, MIDPOINT_CLEARANCE);
}

    private static double[] pointAtHalfLength(List<double[]> pts) {
        if (pts.size() == 1) {
            return pts.get(0);
        }

        double total = 0.0;
        for (int i = 1; i < pts.size(); i++) {
            total += Math.hypot(
                    pts.get(i)[0] - pts.get(i - 1)[0],
                    pts.get(i)[1] - pts.get(i - 1)[1]);
        }

        double target = total / 2.0;
        double acc = 0.0;

        for (int i = 1; i < pts.size(); i++) {
            double x1 = pts.get(i - 1)[0];
            double y1 = pts.get(i - 1)[1];
            double x2 = pts.get(i)[0];
            double y2 = pts.get(i)[1];
            double seg = Math.hypot(x2 - x1, y2 - y1);

            if (acc + seg >= target && seg > 1e-6) {
                double ratio = (target - acc) / seg;
                return new double[]{
                        x1 + (x2 - x1) * ratio,
                        y1 + (y2 - y1) * ratio
                };
            }
            acc += seg;
        }

        return pts.get(pts.size() / 2);
    }

    private static boolean isPointInsideAnyRect(double x, double y, List<Rect> rects) {
        for (Rect rect : rects) {
            if (rect.contains(x, y)) {
                return true;
            }
        }
        return false;
    }

    private static String computeIntersection(Element elem, double tx, double ty, boolean isSrc) {
        String pos = getPositionStr(elem);
        List<Double> nums = parsePosNumbers(pos);
        String tag = elem.getTagName();

        if (tag.equals("junction") && nums.size() >= 3) {
            double cx = nums.get(0);
            double cy = nums.get(1);
            double r = nums.get(2);
            return circleIntersection(cx, cy, r, tx, ty, isSrc);
        }

        if (tag.equals("state") && nums.size() >= 4) {
            double l = nums.get(0);
            double t = nums.get(1);
            double w = nums.get(2);
            double h = nums.get(3);
            return rectIntersection(l + w / 2.0, t + h / 2.0, w, h, tx, ty, tx, ty, isSrc);
        }

        return "[1 0.00 -1.00 0 0.00 0.00 0 0]";
    }

    private static String circleIntersection(double cx, double cy, double r, double tx, double ty, boolean isSrc) {
        return circleIntersectionAtPoint(cx, cy, r, tx, ty, tx, ty, isSrc);
    }

    private static String rectIntersection(double cx, double cy, double w, double h,
                                           double ix, double iy, double guideX, double guideY, boolean isSrc) {
        double l = cx - w / 2.0;
        double r = cx + w / 2.0;
        double t = cy - h / 2.0;
        return rectIntersectionAtPoint(l, t, w, h, ix, iy, guideX, guideY, isSrc);
    }

    private static Element getOrCreateChild(Element parent, String tag) {
        NodeList nl = parent.getElementsByTagName(tag);
        if (nl.getLength() > 0) return (Element) nl.item(0);
        Element e = parent.getOwnerDocument().createElement(tag);
        parent.appendChild(e);
        return e;
    }

    private static String getPositionStr(Element elem) {
        Element p = findP(elem, "position");
        return p == null ? "0 0 100 50" : p.getTextContent();
    }

    private static List<Double> parsePosNumbers(String s) {
        Matcher m = RE_POS_PARTS.matcher(s);
        List<Double> list = new ArrayList<>();
        while (m.find()) list.add(Double.parseDouble(m.group()));
        return list;
    }

    private static Element findP(Element parent, String name) {
        NodeList nl = parent.getElementsByTagName("P");
        for (int i = 0; i < nl.getLength(); i++) {
            Element p = (Element) nl.item(i);
            if (name.equals(p.getAttribute("Name"))) return p;
        }
        return null;
    }

    private static void setP(Element parent, String name, String val) {
        Element p = findP(parent, name);
        if (p == null) {
            p = parent.getOwnerDocument().createElement("P");
            p.setAttribute("Name", name);
            parent.appendChild(p);
        }
        p.setTextContent(val);
    }

    private static void saveXml(Document doc, String path) throws Exception {
        Transformer t = TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        t.setOutputProperty(OutputKeys.INDENT, "yes");
        t.transform(new DOMSource(doc), new StreamResult(new File(path)));
    }

    private static void process(String dotText, String origXml, String outXml) throws Exception {
        DotParseResult dot = parseDot(dotText);
        XmlCatalog xml = loadAndCatalogXml(origXml);
        DotMapping map = buildMapping(dot, xml);
        Mapper mapper = new Mapper(dot.bb[1], PT_TO_PX);

        updateNodePositions(dot, xml, map, mapper);
        updateAllTransitions(dot, xml, map, mapper);

        double cw = mapper.x(dot.bb[0]) + PAD_X * 2;
        double ch = mapper.y(0) + PAD_Y * 2;
        setP(xml.root, "viewLimits", String.format("[0 0 %.2f %.2f]", cw, ch));

        saveXml(xml.doc, outXml);
        System.out.println("DotToXml: 布局已完整写入（节点 + 连线 + 标签 + 箭头）");
    }

    private static class DotParseResult {
        double[] bb;
        Map<String, Map<String, String>> nodes;
        List<DotEdge> edges;

        DotParseResult(double[] b, Map<String, Map<String, String>> n, List<DotEdge> e) {
            bb = b;
            nodes = n;
            edges = e;
        }
    }

    private static class DotEdge {
        String src, dst;
        Map<String, String> attrs;

        DotEdge(String s, String d, Map<String, String> a) {
            src = s;
            dst = d;
            attrs = a;
        }
    }

    private static class XmlCatalog {
        Document doc;
        Element root;
        Map<String, Element> states, junctions, ssid2elem;
        List<Element> transitions;
        Map<String, String> label2ssid;

        XmlCatalog(Document d, Element r, Map<String, Element> s, Map<String, Element> j, List<Element> t, Map<String, String> l2s, Map<String, Element> s2e) {
            doc = d;
            root = r;
            states = s;
            junctions = j;
            transitions = t;
            label2ssid = l2s;
            ssid2elem = s2e;
        }
    }

    private static class DotMapping {
        Map<String, String> dot2ssid;
        Set<String> initialNodes;
        List<String> warnings;

        DotMapping(Map<String, String> m, Set<String> i, List<String> w) {
            dot2ssid = m;
            initialNodes = i;
            warnings = w;
        }
    }

    private static class Rect {
    double left;
    double top;
    double right;
    double bottom;

    Rect(double left, double top, double right, double bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    static Rect fromLtwh(double left, double top, double width, double height) {
        return new Rect(left, top, left + width, top + height);
    }

    static Rect fromCenter(double centerX, double centerY, double width, double height) {
        double left = centerX - width / 2.0;
        double top = centerY - height / 2.0;
        return fromLtwh(left, top, width, height);
    }

    Rect expand(double delta) {
        return new Rect(left - delta, top - delta, right + delta, bottom + delta);
    }

    boolean intersects(Rect other) {
        return left < other.right && right > other.left
                && top < other.bottom && bottom > other.top;
    }

    double overlapArea(Rect other) {
        double w = Math.max(0.0, Math.min(right, other.right) - Math.max(left, other.left));
        double h = Math.max(0.0, Math.min(bottom, other.bottom) - Math.max(top, other.top));
        return w * h;
    }

    boolean contains(double x, double y) {
        return x >= left && x <= right && y >= top && y <= bottom;
    }
}

    private static List<Rect> collectStateRects(XmlCatalog xml) {
        List<Rect> rects = new ArrayList<>();
        for (Element state : xml.states.values()) {
            List<Double> nums = parsePosNumbers(getPositionStr(state));
            if (nums.size() >= 4) {
                rects.add(Rect.fromLtwh(nums.get(0), nums.get(1), nums.get(2), nums.get(3)).expand(LABEL_CLEARANCE));
            }
        }
        return rects;
    }

    private static List<Rect> collectAllEdgeLineRects(List<DotEdge> edges, Mapper mapper) {
        return collectAllEdgeLineRects(edges, mapper, LINE_CLEARANCE);
    }

    private static List<Rect> collectAllEdgeLineRects(List<DotEdge> edges, Mapper mapper, double clearance) {
        List<Rect> rects = new ArrayList<>();
        for (DotEdge edge : edges) {
            rects.addAll(collectEdgeLineRects(edge.attrs, mapper, clearance));
        }
        return rects;
    }

    private static List<Rect> collectEdgeLineRects(Map<String, String> attrs, Mapper mapper) {
        return collectEdgeLineRects(attrs, mapper, LINE_CLEARANCE);
    }

    private static List<Rect> collectEdgeLineRects(Map<String, String> attrs, Mapper mapper, double clearance) {
        List<double[]> ctrl = parseEdgePos(attrs.getOrDefault("pos", ""));
        List<double[]> pts = toPixelPoints(ctrl, mapper);
        List<Rect> rects = new ArrayList<>();

        if (pts.size() == 1) {
            rects.add(Rect.fromCenter(pts.get(0)[0], pts.get(0)[1], clearance * 2, clearance * 2));
            return rects;
        }

        for (int i = 1; i < pts.size(); i++) {
            double x1 = pts.get(i - 1)[0];
            double y1 = pts.get(i - 1)[1];
            double x2 = pts.get(i)[0];
            double y2 = pts.get(i)[1];

            double left = Math.min(x1, x2) - clearance;
            double top = Math.min(y1, y2) - clearance;
            double right = Math.max(x1, x2) + clearance;
            double bottom = Math.max(y1, y2) + clearance;
            rects.add(new Rect(left, top, right, bottom));
        }
        return rects;
    }

    private static List<Rect> buildLineAvoidRects(List<double[]> pts, double clearance) {
        List<Rect> rects = new ArrayList<>();
        if (pts == null || pts.isEmpty()) {
            return rects;
        }

        double sampleStep = Math.max(2.0, clearance);

        if (pts.size() == 1) {
            rects.add(Rect.fromCenter(pts.get(0)[0], pts.get(0)[1], clearance * 2.0, clearance * 2.0));
            return rects;
        }

        for (int i = 1; i < pts.size(); i++) {
            double x1 = pts.get(i - 1)[0];
            double y1 = pts.get(i - 1)[1];
            double x2 = pts.get(i)[0];
            double y2 = pts.get(i)[1];

            double seg = Math.hypot(x2 - x1, y2 - y1);
            if (seg < 1e-6) {
                rects.add(Rect.fromCenter(x1, y1, clearance * 2.0, clearance * 2.0));
                continue;
            }

            int steps = Math.max(1, (int) Math.ceil(seg / sampleStep));
            for (int s = 0; s <= steps; s++) {
                double t = (double) s / steps;
                double x = x1 + (x2 - x1) * t;
                double y = y1 + (y2 - y1) * t;
                rects.add(Rect.fromCenter(x, y, clearance * 2.0, clearance * 2.0));
            }
        }

        return deduplicateRects(rects, 0.5);
    }

    private static List<Rect> deduplicateRects(List<Rect> rects, double tolerance) {
        List<Rect> result = new ArrayList<>();
        for (Rect rect : rects) {
            boolean duplicate = false;
            for (Rect existing : result) {
                if (Math.abs(existing.left - rect.left) <= tolerance
                        && Math.abs(existing.top - rect.top) <= tolerance
                        && Math.abs(existing.right - rect.right) <= tolerance
                        && Math.abs(existing.bottom - rect.bottom) <= tolerance) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                result.add(rect);
            }
        }
        return result;
    }

    private static List<double[]> toPixelPoints(List<double[]> ctrl, Mapper mapper) {
        List<double[]> pts = new ArrayList<>();
        for (double[] p : ctrl) {
            pts.add(new double[]{mapper.x(p[0]), mapper.y(p[1])});
        }
        return pts;
    }

    private static double[] toPixelPoint(double[] pt, Mapper mapper) {
        if (pt == null) {
            return null;
        }
        return new double[]{mapper.x(pt[0]), mapper.y(pt[1])};
    }

    private static double[] findSourceGuidePoint(List<double[]> pts, Element srcElem, double[] fallback) {
        for (double[] p : pts) {
            if (!isPointInsideElement(p[0], p[1], srcElem)) {
                return p;
            }
        }
        if (fallback != null) {
            return fallback;
        }
        return getElementCenter(srcElem);
    }

    private static double[] findDestinationGuidePoint(List<double[]> pts, Element dstElem, double[] fallback) {
        for (int i = pts.size() - 1; i >= 0; i--) {
            double[] p = pts.get(i);
            if (!isPointInsideElement(p[0], p[1], dstElem)) {
                return p;
            }
        }
        if (fallback != null) {
            return fallback;
        }
        return getElementCenter(dstElem);
    }

    private static double[] getElementCenter(Element elem) {
        if (elem == null) {
            return null;
        }

        List<Double> nums = parsePosNumbers(getPositionStr(elem));
        if ("junction".equals(elem.getTagName()) && nums.size() >= 3) {
            return new double[]{nums.get(0), nums.get(1)};
        }
        if ("state".equals(elem.getTagName()) && nums.size() >= 4) {
            return new double[]{nums.get(0) + nums.get(2) / 2.0, nums.get(1) + nums.get(3) / 2.0};
        }
        return null;
    }

    private static double[][] computeShortestBoundaryPair(Element srcElem, Element dstElem, double parallelOffset) {
        double[] srcCenter = getElementCenter(srcElem);
        double[] dstCenter = getElementCenter(dstElem);
        if (srcCenter == null || dstCenter == null) {
            return null;
        }

        if ("state".equals(srcElem.getTagName()) && "state".equals(dstElem.getTagName())) {
            List<Double> s = parsePosNumbers(getPositionStr(srcElem));
            List<Double> d = parsePosNumbers(getPositionStr(dstElem));
            if (s.size() >= 4 && d.size() >= 4) {
                double sl = s.get(0);
                double st = s.get(1);
                double sw = s.get(2);
                double sh = s.get(3);
                double sr = sl + sw;
                double sb = st + sh;

                double dl = d.get(0);
                double dt = d.get(1);
                double dw = d.get(2);
                double dh = d.get(3);
                double dr = dl + dw;
                double db = dt + dh;

                double scx = sl + sw / 2.0;
                double scy = st + sh / 2.0;
                double dcx = dl + dw / 2.0;
                double dcy = dt + dh / 2.0;

                if (Math.abs(dcx - scx) >= Math.abs(dcy - scy)) {
                    double sy = clamp(scy + parallelOffset, st, sb);
                    double dy = clamp(dcy + parallelOffset, dt, db);

                    if (dcx >= scx) {
                        return new double[][]{
                                {sr, sy},
                                {dl, dy}
                        };
                    } else {
                        return new double[][]{
                                {sl, sy},
                                {dr, dy}
                        };
                    }
                } else {
                    double sx = clamp(scx + parallelOffset, sl, sr);
                    double dx = clamp(dcx + parallelOffset, dl, dr);

                    if (dcy >= scy) {
                        return new double[][]{
                                {sx, sb},
                                {dx, dt}
                        };
                    } else {
                        return new double[][]{
                                {sx, st},
                                {dx, db}
                        };
                    }
                }
            }
        }

        double[] srcPoint = nearestBoundaryPointOnElement(srcElem, dstCenter[0], dstCenter[1]);
        double[] dstPoint = nearestBoundaryPointOnElement(dstElem, srcCenter[0], srcCenter[1]);
        if (srcPoint == null || dstPoint == null) {
            return null;
        }

        srcPoint = nearestBoundaryPointOnElement(srcElem, dstPoint[0], dstPoint[1]);
        dstPoint = nearestBoundaryPointOnElement(dstElem, srcPoint[0], srcPoint[1]);

        return new double[][]{srcPoint, dstPoint};
    }

    private static double[] nearestBoundaryPointOnElement(Element elem, double tx, double ty) {
        if (elem == null) {
            return null;
        }

        List<Double> nums = parsePosNumbers(getPositionStr(elem));

        if ("junction".equals(elem.getTagName()) && nums.size() >= 3) {
            double cx = nums.get(0);
            double cy = nums.get(1);
            double r = nums.get(2);

            double dx = tx - cx;
            double dy = ty - cy;
            double len = Math.hypot(dx, dy);
            if (len < 1e-9) {
                return new double[]{cx + r, cy};
            }

            return new double[]{cx + r * dx / len, cy + r * dy / len};
        }

        if ("state".equals(elem.getTagName()) && nums.size() >= 4) {
            double l = nums.get(0);
            double t = nums.get(1);
            double w = nums.get(2);
            double h = nums.get(3);
            double r = l + w;
            double b = t + h;

            double x = clamp(tx, l, r);
            double y = clamp(ty, t, b);

            boolean insideX = tx >= l && tx <= r;
            boolean insideY = ty >= t && ty <= b;

            if (insideX && insideY) {
                double dl = Math.abs(tx - l);
                double dr = Math.abs(tx - r);
                double dt = Math.abs(ty - t);
                double db = Math.abs(ty - b);

                double min = dt;
                x = tx;
                y = t;

                if (dr < min) {
                    min = dr;
                    x = r;
                    y = ty;
                }
                if (db < min) {
                    min = db;
                    x = tx;
                    y = b;
                }
                if (dl < min) {
                    x = l;
                    y = ty;
                }

                x = clamp(x, l, r);
                y = clamp(y, t, b);
            }

            return new double[]{x, y};
        }

        return null;
    }

    private static void assignParallelOffsets(List<PendingTransition> pending) {
        Map<String, List<PendingTransition>> groups = new LinkedHashMap<>();

        for (PendingTransition p : pending) {
            if (p.isDefault || p.srcElem == null || p.dstElem == null) {
                continue;
            }
            String key = getUndirectedPairKey(p.srcElem, p.dstElem);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
        }

        for (List<PendingTransition> group : groups.values()) {
            List<PendingTransition> canonical = new ArrayList<>();
            List<PendingTransition> reverse = new ArrayList<>();

            for (PendingTransition p : group) {
                if (isCanonicalDirection(p.srcElem, p.dstElem)) {
                    canonical.add(p);
                } else {
                    reverse.add(p);
                }
            }

            assignOffsetsOnSide(canonical, -1.0);
            assignOffsetsOnSide(reverse, 1.0);
        }
    }

    private static boolean isCanonicalDirection(Element srcElem, Element dstElem) {
        return getElementKey(srcElem).compareTo(getElementKey(dstElem)) <= 0;
    }

    private static void assignOffsetsOnSide(List<PendingTransition> group, double sideSign) {
        int n = group.size();
        if (n == 0) {
            return;
        }

        double baseOffset = sideSign * PARALLEL_EDGE_GAP;
        for (int i = 0; i < n; i++) {
            double spread = (i - (n - 1) / 2.0) * PARALLEL_EDGE_GAP;
            group.get(i).parallelOffset = baseOffset + spread;
        }
    }

    private static String getUndirectedPairKey(Element a, Element b) {
        String ka = getElementKey(a);
        String kb = getElementKey(b);
        return ka.compareTo(kb) <= 0 ? ka + "|" + kb : kb + "|" + ka;
    }

    private static String getElementKey(Element elem) {
        if (elem == null) {
            return "NULL";
        }
        return elem.getTagName() + ":" + elem.getAttribute("SSID");
    }

    private static List<double[]> buildRoutedPoints(List<double[]> ctrlPx, Element srcElem, Element dstElem,
                                                    String srcIntersection, String dstIntersection) {
        List<double[]> pts = new ArrayList<>();

        if (srcIntersection != null) {
            double[] p = parseIntersectionPoint(srcIntersection);
            appendPoint(pts, p[0], p[1]);
        }

        for (double[] p : ctrlPx) {
            if (isPointInsideElement(p[0], p[1], srcElem) || isPointInsideElement(p[0], p[1], dstElem)) {
                continue;
            }
            appendPoint(pts, p[0], p[1]);
        }

        if (dstIntersection != null) {
            double[] p = parseIntersectionPoint(dstIntersection);
            appendPoint(pts, p[0], p[1]);
        }

        return pts;
    }

    private static String computeIntersectionFromAnchor(Element elem, double ix, double iy, double guideX, double guideY, boolean isSrc) {
        List<Double> nums = parsePosNumbers(getPositionStr(elem));
        String tag = elem.getTagName();

        if ("junction".equals(tag) && nums.size() >= 3) {
            return circleIntersectionAtPoint(nums.get(0), nums.get(1), nums.get(2), ix, iy, guideX, guideY, isSrc);
        }

        if ("state".equals(tag) && nums.size() >= 4) {
            return rectIntersectionAtPoint(nums.get(0), nums.get(1), nums.get(2), nums.get(3), ix, iy, guideX, guideY, isSrc);
        }

        return computeIntersection(elem, guideX, guideY, isSrc);
    }

    private static String circleIntersectionAtPoint(double cx, double cy, double r,
                                                    double ix, double iy, double guideX, double guideY, boolean isSrc) {
        double dx = ix - cx;
        double dy = iy - cy;
        double d = Math.hypot(dx, dy);
        if (d < 1e-9) {
            d = 1e-9;
        }

        double bx = cx + r * dx / d;
        double by = cy + r * dy / d;

        double vx = ix - cx;
        double vy = iy - cy;
        int face;
        if (Math.abs(vx) >= Math.abs(vy)) {
            face = vx >= 0.0 ? 2 : 4;
        } else {
            face = vy >= 0.0 ? 3 : 1;
        }

        double dirX = guideX - ix;
        double dirY = guideY - iy;
        double dirLen = Math.hypot(dirX, dirY);

        double nx;
        double ny;
        if (dirLen > 1e-9) {
            nx = dirX / dirLen;
            ny = dirY / dirLen;
        } else {
            nx = dx / d;
            ny = dy / d;
        }

        double outX = bx;
        double outY = by;
        if (!isSrc) {
            double toCenterX = cx - bx;
            double toCenterY = cy - by;
            double toCenterLen = Math.hypot(toCenterX, toCenterY);
            if (toCenterLen > 1e-6) {
                outX += toCenterX / toCenterLen * JUNCTION_ARROW_TIP_INSET;
                outY += toCenterY / toCenterLen * JUNCTION_ARROW_TIP_INSET;
            }
        }

        return String.format("[%d %.2f %.2f %.2f %.2f %.2f 0 0]", face, nx, ny, 0.0, outX, outY);
    }

    private static String rectIntersectionAtPoint(double l, double t, double w, double h,
                                                  double ix, double iy, double guideX, double guideY, boolean isSrc) {
        double r = l + w;
        double b = t + h;

        double dl = Math.abs(ix - l);
        double dr = Math.abs(ix - r);
        double dt = Math.abs(iy - t);
        double db = Math.abs(iy - b);

        int face = 1;
        double min = dt;

        if (dr < min) {
            min = dr;
            face = 2;
        }
        if (db < min) {
            min = db;
            face = 3;
        }
        if (dl < min) {
            face = 4;
        }

        double x = ix;
        double y = iy;
        double tt;

        if (face == 1) {
            y = t;
            x = clamp(ix, l, r);
            tt = w <= 1e-9 ? 0.5 : (x - l) / w;
        } else if (face == 2) {
            x = r;
            y = clamp(iy, t, b);
            tt = h <= 1e-9 ? 0.5 : (y - t) / h;
        } else if (face == 3) {
            y = b;
            x = clamp(ix, l, r);
            tt = w <= 1e-9 ? 0.5 : (x - l) / w;
        } else {
            x = l;
            y = clamp(iy, t, b);
            tt = h <= 1e-9 ? 0.5 : (y - t) / h;
        }

        double dirX = guideX - ix;
        double dirY = guideY - iy;
        double dirLen = Math.hypot(dirX, dirY);

        double nx;
        double ny;
        if (dirLen > 1e-9) {
            nx = dirX / dirLen;
            ny = dirY / dirLen;
        } else if (face == 1) {
            nx = 0.0;
            ny = -1.0;
        } else if (face == 2) {
            nx = 1.0;
            ny = 0.0;
        } else if (face == 3) {
            nx = 0.0;
            ny = 1.0;
        } else {
            nx = -1.0;
            ny = 0.0;
        }

        if (!isSrc) {
            x -= nx * STATE_ARROW_TIP_INSET;
            y -= ny * STATE_ARROW_TIP_INSET;
        }

        return String.format("[%d %.2f %.2f %.2f %.2f %.2f 0 0]", face, nx, ny, tt, x, y);
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double[] pushPointOutsideRects(double x, double y, List<Rect> rects, double clearance) {
        double bestX = x;
        double bestY = y;
        double bestMove = Double.MAX_VALUE;

        for (Rect rect : rects) {
            if (!rect.contains(x, y)) {
                continue;
            }

            double[][] candidates = new double[][]{
                    {rect.left - clearance, y},
                    {rect.right + clearance, y},
                    {x, rect.top - clearance},
                    {x, rect.bottom + clearance}
            };

            for (double[] c : candidates) {
                double move = Math.hypot(c[0] - x, c[1] - y);
                if (move < bestMove) {
                    bestMove = move;
                    bestX = c[0];
                    bestY = c[1];
                }
            }
        }

        return new double[]{bestX, bestY};
    }

    private static double estimateLabelWidth(String label) {
        String[] lines = (label == null || label.isEmpty()) ? new String[]{""} : label.split("\\R", -1);
        int maxChars = 0;
        for (String line : lines) {
            maxChars = Math.max(maxChars, line.length());
        }
        return Math.max(30.0, maxChars * LABEL_CHAR_W + LABEL_PAD_X * 2);
    }

    private static double estimateLabelHeight(String label) {
        int lineCount = (label == null || label.isEmpty()) ? 1 : label.split("\\R", -1).length;
        return Math.max(16.0, lineCount * LABEL_LINE_H + LABEL_PAD_Y * 2);
    }

    private static boolean intersectsAny(Rect rect, List<Rect> blockedRects) {
        for (Rect blocked : blockedRects) {
            if (rect.intersects(blocked)) {
                return true;
            }
        }
        return false;
    }

    private static double totalOverlapArea(Rect rect, List<Rect> blockedRects) {
        double area = 0.0;
        for (Rect blocked : blockedRects) {
            area += rect.overlapArea(blocked);
        }
        return area;
    }

    private static double[] getLabelAnchor(Map<String, String> attrs, Mapper mapper) {
        String lpStr = attrs.getOrDefault("xlp", attrs.getOrDefault("lp", ""));
        if (!lpStr.isEmpty()) {
            double[] lp = parseXY(lpStr);
            return new double[]{mapper.x(lp[0]), mapper.y(lp[1])};
        }

        EdgeGeometry geometry = parseEdgeGeometry(attrs.getOrDefault("pos", ""));
        List<double[]> pts = toPixelPoints(geometry.controlPtsPt, mapper);
        if (!pts.isEmpty()) {
            return pointAtHalfLength(pts);
        }
        return new double[]{0, 0};
    }

    private static double[] resolveLabelPosition(String label, double centerX, double centerY,
                                                 List<double[]> effectiveLinePts, List<Rect> blockedRects,
                                                 double preferredSideSign) {
        double w = estimateLabelWidth(label);
        double h = estimateLabelHeight(label);

        if (effectiveLinePts == null || effectiveLinePts.isEmpty()) {
            Rect fallback = Rect.fromCenter(centerX, centerY, w, h);
            return new double[]{fallback.left, fallback.top, w, h};
        }

        double anchorSampleStep = computeAdaptiveAnchorSampleStep(w, h, effectiveLinePts);
        List<double[]> anchors = samplePolylinePoints(effectiveLinePts, anchorSampleStep);
        double[] lineMid = pointAtHalfLength(effectiveLinePts);

        Rect bestRect = null;
        double bestScore = Double.MAX_VALUE;

        for (double[] anchor : anchors) {
            double baseAngle = getPreferredSearchBaseAngle(anchor, effectiveLinePts, centerX, centerY, preferredSideSign);
            double requiredGap = computeRequiredLabelGap(anchor, effectiveLinePts, w, h);

            for (int ring = 0; ring <= LABEL_SEARCH_RINGS; ring++) {
                double radius = requiredGap + ring * LABEL_SEARCH_STEP;
                List<Double> angleOffsets = buildOrderedAngleOffsets(radius);

                for (double angleOffset : angleOffsets) {
                    double angle = baseAngle + angleOffset;
                    double cx = anchor[0] + Math.cos(angle) * radius;
                    double cy = anchor[1] + Math.sin(angle) * radius;

                    double selfLineDistance = distancePointToPolyline(cx, cy, effectiveLinePts);
                    if (selfLineDistance + 0.25 < requiredGap) {
                        continue;
                    }

                    Rect candidate = Rect.fromCenter(cx, cy, w, h);

                    double anglePenalty = Math.abs(angleOffset) * radius * 1.5;
                    double originalHintPenalty = Math.hypot(cx - centerX, cy - centerY) * 0.005;
                    double middlePenalty = Math.hypot(anchor[0] - lineMid[0], anchor[1] - lineMid[1]) * 0.45;

                    double score = scoreLabelRectNearLine(
                            candidate,
                            blockedRects,
                            effectiveLinePts,
                            requiredGap,
                            anchor[0],
                            anchor[1]) + anglePenalty + originalHintPenalty + middlePenalty;

                    if (!intersectsAny(candidate, blockedRects)) {
                        return new double[]{candidate.left, candidate.top, w, h};
                    }

                    if (score < bestScore) {
                        bestScore = score;
                        bestRect = candidate;
                    }
                }
            }
        }

        if (bestRect == null) {
            double fallbackGap = computeRequiredLabelGap(lineMid, effectiveLinePts, w, h);
            bestRect = Rect.fromCenter(lineMid[0], lineMid[1] - fallbackGap, w, h);
        }

        return new double[]{bestRect.left, bestRect.top, w, h};
    }

    private static double computeAdaptiveAnchorSampleStep(double labelWidth, double labelHeight, List<double[]> linePts) {
        double lineLength = polylineLength(linePts);
        if (lineLength < 1e-6) {
            return 4.0;
        }

        double size = Math.max(labelWidth, labelHeight);

        double byLabelSize = 240.0 / Math.max(size, 40.0);
        double byLineLength = lineLength / 120.0;

        double step = Math.min(byLabelSize, byLineLength);
        return clamp(step, 0.5, 6.0);
    }

    private static List<double[]> samplePolylinePoints(List<double[]> pts, double step) {
        List<double[]> samples = new ArrayList<>();
        if (pts == null || pts.isEmpty()) {
            return samples;
        }

        if (pts.size() == 1) {
            samples.add(new double[]{pts.get(0)[0], pts.get(0)[1]});
            return samples;
        }

        double total = polylineLength(pts);
        if (total < 1e-6) {
            samples.add(new double[]{pts.get(0)[0], pts.get(0)[1]});
            return samples;
        }

        double mid = total / 2.0;
        samples.add(pointAtDistanceAlongPolyline(pts, mid));

        for (double offset = step; offset <= total / 2.0 + 1e-6; offset += step) {
            double left = mid - offset;
            double right = mid + offset;

            if (left >= 0.0) {
                samples.add(pointAtDistanceAlongPolyline(pts, left));
            }
            if (right <= total) {
                samples.add(pointAtDistanceAlongPolyline(pts, right));
            }
        }

        return deduplicateNearbyPoints(samples, 0.5);
    }

    private static List<double[]> deduplicateNearbyPoints(List<double[]> pts, double minDistance) {
        List<double[]> result = new ArrayList<>();
        for (double[] p : pts) {
            boolean duplicate = false;
            for (double[] existing : result) {
                if (Math.hypot(existing[0] - p[0], existing[1] - p[1]) <= minDistance) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                result.add(new double[]{p[0], p[1]});
            }
        }
        return result;
    }

    private static double polylineLength(List<double[]> pts) {
        double total = 0.0;
        for (int i = 1; i < pts.size(); i++) {
            total += Math.hypot(
                    pts.get(i)[0] - pts.get(i - 1)[0],
                    pts.get(i)[1] - pts.get(i - 1)[1]);
        }
        return total;
    }

    private static double[] pointAtDistanceAlongPolyline(List<double[]> pts, double distance) {
        if (pts == null || pts.isEmpty()) {
            return new double[]{0, 0};
        }
        if (pts.size() == 1) {
            return new double[]{pts.get(0)[0], pts.get(0)[1]};
        }

        double remaining = distance;
        for (int i = 1; i < pts.size(); i++) {
            double x1 = pts.get(i - 1)[0];
            double y1 = pts.get(i - 1)[1];
            double x2 = pts.get(i)[0];
            double y2 = pts.get(i)[1];
            double seg = Math.hypot(x2 - x1, y2 - y1);

            if (remaining <= seg && seg > 1e-6) {
                double ratio = remaining / seg;
                return new double[]{
                        x1 + (x2 - x1) * ratio,
                        y1 + (y2 - y1) * ratio
                };
            }
            remaining -= seg;
        }

        double[] last = pts.get(pts.size() - 1);
        return new double[]{last[0], last[1]};
    }

    private static double getPreferredSearchBaseAngle(double[] anchor, List<double[]> linePts,
                                                      double refX, double refY, double preferredSideSign) {
        int segIndex = findNearestSegmentIndex(anchor[0], anchor[1], linePts);
        if (segIndex < 0 || segIndex >= linePts.size() - 1) {
            return Math.atan2(refY - anchor[1], refX - anchor[0]);
        }

        double[] p1 = linePts.get(segIndex);
        double[] p2 = linePts.get(segIndex + 1);

        double dx = p2[0] - p1[0];
        double dy = p2[1] - p1[1];
        double len = Math.hypot(dx, dy);
        if (len < 1e-6) {
            return Math.atan2(refY - anchor[1], refX - anchor[0]);
        }

        if (dx < 0.0 || (Math.abs(dx) < 1e-6 && dy < 0.0)) {
            dx = -dx;
            dy = -dy;
        }

        len = Math.hypot(dx, dy);
        double px = -dy / len;
        double py = dx / len;

        if (preferredSideSign > 1e-6) {
            return Math.atan2(py, px);
        }
        if (preferredSideSign < -1e-6) {
            return Math.atan2(-py, -px);
        }

        double c1x = anchor[0] + px;
        double c1y = anchor[1] + py;
        double c2x = anchor[0] - px;
        double c2y = anchor[1] - py;

        double d1 = Math.hypot(c1x - refX, c1y - refY);
        double d2 = Math.hypot(c2x - refX, c2y - refY);

        if (d1 <= d2) {
            return Math.atan2(py, px);
        }
        return Math.atan2(-py, -px);
    }

    private static double computeRequiredLabelGap(double[] anchor, List<double[]> linePts,
                                                  double labelWidth, double labelHeight) {
        int segIndex = findNearestSegmentIndex(anchor[0], anchor[1], linePts);
        if (segIndex < 0 || segIndex >= linePts.size() - 1) {
            return Math.max(labelWidth, labelHeight) / 2.0 + LABEL_TO_LINE_CLEARANCE + 1.0;
        }

        double[] p1 = linePts.get(segIndex);
        double[] p2 = linePts.get(segIndex + 1);

        double dx = p2[0] - p1[0];
        double dy = p2[1] - p1[1];
        double len = Math.hypot(dx, dy);
        if (len < 1e-6) {
            return Math.max(labelWidth, labelHeight) / 2.0 + LABEL_TO_LINE_CLEARANCE + 1.0;
        }

        if (dx < 0.0 || (Math.abs(dx) < 1e-6 && dy < 0.0)) {
            dx = -dx;
            dy = -dy;
        }

        len = Math.hypot(dx, dy);
        double nx = -dy / len;
        double ny = dx / len;

        double halfSpanAlongNormal = Math.abs(nx) * labelWidth / 2.0 + Math.abs(ny) * labelHeight / 2.0;
        return halfSpanAlongNormal + LABEL_TO_LINE_CLEARANCE + 1.0;
    }

    private static int findNearestSegmentIndex(double x, double y, List<double[]> pts) {
        if (pts == null || pts.size() < 2) {
            return -1;
        }

        int bestIndex = -1;
        double bestDist = Double.MAX_VALUE;

        for (int i = 1; i < pts.size(); i++) {
            double[] p = nearestPointOnSegment(
                    x, y,
                    pts.get(i - 1)[0], pts.get(i - 1)[1],
                    pts.get(i)[0], pts.get(i)[1]);
            double dist = Math.hypot(x - p[0], y - p[1]);
            if (dist < bestDist) {
                bestDist = dist;
                bestIndex = i - 1;
            }
        }

        return bestIndex;
    }

    private static List<Double> buildOrderedAngleOffsets(double radius) { double effectiveRadius = Math.max(radius, 1.0);
        double arcStepPx = 2.0;
        double minStepRad = Math.toRadians(1.0);
        double maxStepRad = Math.toRadians(10.0);

        double step = clamp(arcStepPx / effectiveRadius, minStepRad, maxStepRad);
        int stepCount = Math.max(1, (int) Math.ceil(Math.PI / step));

        List<Double> offsets = new ArrayList<>(stepCount * 2 + 1);
        offsets.add(0.0);

        for (int i = 1; i <= stepCount; i++) {
            double offset = i * step;
            offsets.add(offset);
            offsets.add(-offset);
        }

        return offsets;
    }

    private static double[] getPreferredLabelCenter(double x, double y, List<double[]> linePts, double labelH) {
        if (linePts == null || linePts.isEmpty()) {
            return new double[]{x, y};
        }

        double[] nearest = nearestPointOnPolyline(x, y, linePts);
        double dx = 1.0;
        double dy = 0.0;

        if (linePts.size() >= 2) {
            double[] p0 = linePts.get(0);
            double[] p1 = linePts.get(linePts.size() - 1);
            dx = p1[0] - p0[0];
            dy = p1[1] - p0[1];
        }

        double len = Math.hypot(dx, dy);
        double px = len > 1e-6 ? -dy / len : 0.0;
        double py = len > 1e-6 ? dx / len : -1.0;
        double gap = labelH / 2.0 + 8.0;

        double cx1 = nearest[0] + px * gap;
        double cy1 = nearest[1] + py * gap;
        double cx2 = nearest[0] - px * gap;
        double cy2 = nearest[1] - py * gap;

        double d1 = Math.hypot(cx1 - x, cy1 - y);
        double d2 = Math.hypot(cx2 - x, cy2 - y);

        return d1 <= d2 ? new double[]{cx1, cy1} : new double[]{cx2, cy2};
    }

    private static double scoreLabelRectNearLine(Rect rect, List<Rect> blockedRects, List<double[]> linePts,
                                                 double desiredGap, double baseCenterX, double baseCenterY) {
        double overlap = totalOverlapArea(rect, blockedRects);
        double cx = (rect.left + rect.right) / 2.0;
        double cy = (rect.top + rect.bottom) / 2.0;
        double lineDist = distancePointToPolyline(cx, cy, linePts);
        double gapPenalty = Math.abs(lineDist - desiredGap);
        double movePenalty = Math.hypot(cx - baseCenterX, cy - baseCenterY);

        return overlap * 100000.0 + gapPenalty * 20.0 + movePenalty;
    }

    private static double distancePointToPolyline(double x, double y, List<double[]> pts) {
        if (pts == null || pts.isEmpty()) {
            return 0.0;
        }
        if (pts.size() == 1) {
            return Math.hypot(x - pts.get(0)[0], y - pts.get(0)[1]);
        }

        double best = Double.MAX_VALUE;
        for (int i = 1; i < pts.size(); i++) {
            double[] p = nearestPointOnSegment(x, y, pts.get(i - 1)[0], pts.get(i - 1)[1], pts.get(i)[0], pts.get(i)[1]);
            best = Math.min(best, Math.hypot(x - p[0], y - p[1]));
        }
        return best;
    }

    private static double[] nearestPointOnPolyline(double x, double y, List<double[]> pts) {
        if (pts == null || pts.isEmpty()) {
            return new double[]{x, y};
        }
        if (pts.size() == 1) {
            return new double[]{pts.get(0)[0], pts.get(0)[1]};
        }

        double[] bestPoint = null;
        double best = Double.MAX_VALUE;

        for (int i = 1; i < pts.size(); i++) {
            double[] p = nearestPointOnSegment(x, y, pts.get(i - 1)[0], pts.get(i - 1)[1], pts.get(i)[0], pts.get(i)[1]);
            double dist = Math.hypot(x - p[0], y - p[1]);
            if (dist < best) {
                best = dist;
                bestPoint = p;
            }
        }

        return bestPoint == null ? new double[]{x, y} : bestPoint;
    }

    private static double[] nearestPointOnSegment(double px, double py, double x1, double y1, double x2, double y2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double len2 = dx * dx + dy * dy;
        if (len2 < 1e-9) {
            return new double[]{x1, y1};
        }

        double t = ((px - x1) * dx + (py - y1) * dy) / len2;
        t = clamp(t, 0.0, 1.0);
        return new double[]{x1 + t * dx, y1 + t * dy};
    }

    private static double[] parseIntersectionPoint(String s) {
        List<Double> nums = parsePosNumbers(s);
        if (nums.size() >= 6) {
            return new double[]{nums.get(4), nums.get(5)};
        }
        return new double[]{0, 0};
    }

    private static String buildDefaultSourceIntersection(double[] sourcePoint, double[] guidePoint) {
        double x = sourcePoint[0];
        double y = sourcePoint[1];

        if (guidePoint == null) {
            return String.format("[0 0.00 1.00 0 %.2f %.2f 0 0]", x, y);
        }

        double dx = guidePoint[0] - x;
        double dy = guidePoint[1] - y;
        double len = Math.hypot(dx, dy);

        if (len < 1e-9) {
            return String.format("[0 0.00 1.00 0 %.2f %.2f 0 0]", x, y);
        }

        double nx = dx / len;
        double ny = dy / len;
        return String.format("[0 %.2f %.2f 0 %.2f %.2f 0 0]", nx, ny, x, y);
    }

    private static List<double[]> buildStraightRoute(String srcIntersection, String dstIntersection) {
        List<double[]> pts = new ArrayList<>();
        if (srcIntersection == null || dstIntersection == null) {
            return pts;
        }

        double[] src = parseIntersectionPoint(srcIntersection);
        double[] dst = parseIntersectionPoint(dstIntersection);

        appendPoint(pts, src[0], src[1]);
        appendPoint(pts, dst[0], dst[1]);
        return pts;
    }

    private static void appendPoint(List<double[]> pts, double x, double y) {
        if (pts.isEmpty()) {
            pts.add(new double[]{x, y});
            return;
        }

        double[] last = pts.get(pts.size() - 1);
        if (Math.hypot(last[0] - x, last[1] - y) > 0.5) {
            pts.add(new double[]{x, y});
        }
    }

    private static boolean isPointInsideElement(double x, double y, Element elem) {
        if (elem == null) {
            return false;
        }

        List<Double> nums = parsePosNumbers(getPositionStr(elem));
        if ("junction".equals(elem.getTagName()) && nums.size() >= 3) {
            double cx = nums.get(0);
            double cy = nums.get(1);
            double r = nums.get(2);
            return Math.hypot(x - cx, y - cy) <= r + 1.0;
        }

        if ("state".equals(elem.getTagName()) && nums.size() >= 4) {
            double l = nums.get(0);
            double t = nums.get(1);
            double w = nums.get(2);
            double h = nums.get(3);
            return x >= l - 1.0 && x <= l + w + 1.0 && y >= t - 1.0 && y <= t + h + 1.0;
        }

        return false;
    }

    private static class EdgeGeometry {
        double[] srcAnchorPt;
        double[] dstAnchorPt;
        List<double[]> controlPtsPt;

        EdgeGeometry(double[] srcAnchorPt, double[] dstAnchorPt, List<double[]> controlPtsPt) {
            this.srcAnchorPt = srcAnchorPt;
            this.dstAnchorPt = dstAnchorPt;
            this.controlPtsPt = controlPtsPt;
        }
    }

    private static class PendingTransition {
        Element transition;
        Map<String, String> attrs;
        Element srcElem;
        Element dstElem;
        boolean isDefault;
        double[] labelAnchor;
        double parallelOffset;
        TransitionLayout layout;

        PendingTransition(Element transition, Map<String, String> attrs, Element srcElem, Element dstElem,
                          boolean isDefault, double[] labelAnchor) {
            this.transition = transition;
            this.attrs = attrs;
            this.srcElem = srcElem;
            this.dstElem = dstElem;
            this.isDefault = isDefault;
            this.labelAnchor = labelAnchor;
            this.parallelOffset = 0.0;
            this.layout = null;
        }
    }

    private static class TransitionLayout {
        List<double[]> effectivePts;
        double sx;
        double sy;
        double ex;
        double ey;

        TransitionLayout(List<double[]> effectivePts, double sx, double sy, double ex, double ey) {
            this.effectivePts = effectivePts;
            this.sx = sx;
            this.sy = sy;
            this.ex = ex;
            this.ey = ey;
        }
    }
}