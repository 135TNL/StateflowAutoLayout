import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.*;

/**
 * 将 Stateflow XML 文件解析为完整 DOT 格式（包含所有 state 和 junction 节点及所有迁移）
 * 为 junction 节点生成圆形节点，标签为 "J" + SSID。
 * 保留状态节点的标签格式 "名称\nentry: 动作"。
 * 将没有源节点的迁移视为从特殊初始节点 __initial__ 出发。
 */
public class StateflowXmlToDot {

    private static final double PT_TO_PX = 96.0 / 72.0;

    // 节点信息：SSID -> NodeInfo
    private static Map<String, NodeInfo> nodeMap = new LinkedHashMap<>();
    // 所有迁移边（使用显示 ID）
    private static List<Edge> edges = new ArrayList<>();

    static class NodeInfo {
        String ssid;
        String displayId;
        String label;
        boolean isState;

        Double widthPx;
        Double heightPx;
        Integer fontSizePx;

        NodeInfo(String ssid, String displayId, String label, boolean isState) {
            this(ssid, displayId, label, isState, null, null, null);
        }

        NodeInfo(String ssid, String displayId, String label, boolean isState,
                 Double widthPx, Double heightPx, Integer fontSizePx) {
            this.ssid = ssid;
            this.displayId = displayId;
            this.label = label;
            this.isState = isState;
            this.widthPx = widthPx;
            this.heightPx = heightPx;
            this.fontSizePx = fontSizePx;
        }
    }

    static class Edge {
        String sourceDisplayId;
        String targetDisplayId;
        String execOrder;
        String condition;

        Edge(String sourceDisplayId, String targetDisplayId, String execOrder, String condition) {
            this.sourceDisplayId = sourceDisplayId;
            this.targetDisplayId = targetDisplayId;
            this.execOrder = execOrder;
            this.condition = condition;
        }
    }

    public static void main(String[] args) {
        // 校验命令行参数
        if (args.length != 2) {
            System.err.println("使用方法: java StateflowXmlToDot <XML文件路径> <DOT文件输出路径>");
            System.err.println("示例: java StateflowXmlToDot D:/chart_41.xml D:/state_machine.dot");
            System.exit(1); // 非0退出码表示执行失败
        }

        // 从命令行参数获取路径
        String xmlFilePath = args[0];
        String dotFilePath = args[1];

        // 验证输入文件是否存在
        File xmlFile = new File(xmlFilePath);
        if (!xmlFile.exists()) {
            System.err.println("错误: 指定的XML文件不存在 - " + xmlFilePath);
            System.exit(1);
        }

        parseXml(xmlFilePath);
        generateDotFile(dotFilePath);

        System.out.println("解析完成！DOT 文件已生成至：" + dotFilePath);
    }

    private static void parseXml(String xmlFilePath) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(new File(xmlFilePath));
            doc.getDocumentElement().normalize();

            NodeList stateNodes = doc.getElementsByTagName("state");
            for (int i = 0; i < stateNodes.getLength(); i++) {
                Element stateElem = (Element) stateNodes.item(i);
                String ssid = stateElem.getAttribute("SSID");
                String labelString = getChildElementValue(stateElem, "P", "Name", "labelString");
                if (labelString == null) {
                    labelString = "State_" + ssid;
                }

                StateLabel parsed = parseStateLabel(labelString.trim());
                String displayId = parsed.name;
                String label = parsed.label;

                Double widthPx = null;
                Double heightPx = null;
                String pos = getChildElementValue(stateElem, "P", "Name", "position");
                if (pos != null) {
                    double[] vals = parsePositionValues(pos);
                    if (vals != null && vals.length >= 4) {
                        widthPx = vals[2];
                        heightPx = vals[3];
                    }
                }

                Integer fontSizePx = null;
                String fontSize = getChildElementValue(stateElem, "P", "Name", "fontSize");
                if (fontSize != null) {
                    try {
                        fontSizePx = Integer.parseInt(fontSize.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }

                nodeMap.put(ssid, new NodeInfo(ssid, displayId, label, true, widthPx, heightPx, fontSizePx));
            }

            NodeList junctionNodes = doc.getElementsByTagName("junction");
            for (int i = 0; i < junctionNodes.getLength(); i++) {
                Element junctionElem = (Element) junctionNodes.item(i);
                String ssid = junctionElem.getAttribute("SSID");
                String displayId = "J" + ssid;
                String label = displayId;

                Double widthPx = null;
                Double heightPx = null;
                String pos = getChildElementValue(junctionElem, "P", "Name", "position");
                if (pos != null) {
                    double[] vals = parsePositionValues(pos);
                    if (vals != null) {
                        if (vals.length == 3) {
                            widthPx = vals[2] * 2.0;
                            heightPx = vals[2] * 2.0;
                        } else if (vals.length >= 4) {
                            widthPx = vals[2];
                            heightPx = vals[3];
                        }
                    }
                }

                nodeMap.put(ssid, new NodeInfo(ssid, displayId, label, false, widthPx, heightPx, null));
            }

            NodeList transitionNodes = doc.getElementsByTagName("transition");
            for (int i = 0; i < transitionNodes.getLength(); i++) {
                Element transElem = (Element) transitionNodes.item(i);

                String execOrder = getChildElementValue(transElem, "P", "Name", "executionOrder");
                if (execOrder == null) {
                    execOrder = "";
                }

                String condition = getChildElementValue(transElem, "P", "Name", "labelString");
                if (condition == null) {
                    condition = "";
                }
                if (condition.startsWith("[") && condition.endsWith("]")) {
                    condition = condition.substring(1, condition.length() - 1);
                }

                Element srcElem = getFirstChildElementByTagName(transElem, "src");
                String srcSSID = srcElem != null ? getChildElementValue(srcElem, "P", "Name", "SSID") : null;

                Element dstElem = getFirstChildElementByTagName(transElem, "dst");
                String dstSSID = dstElem != null ? getChildElementValue(dstElem, "P", "Name", "SSID") : null;

                if (dstSSID == null || !nodeMap.containsKey(dstSSID)) {
                    continue;
                }

                String srcDisplayId;
                if (srcSSID == null) {
                    srcDisplayId = "__initial__";
                } else {
                    NodeInfo srcNode = nodeMap.get(srcSSID);
                    if (srcNode == null) {
                        continue;
                    }
                    srcDisplayId = srcNode.displayId;
                }

                String dstDisplayId = nodeMap.get(dstSSID).displayId;
                edges.add(new Edge(srcDisplayId, dstDisplayId, execOrder, condition));
            }

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /** 解析状态标签，返回名称和显示标签 */
    private static StateLabel parseStateLabel(String raw) {
        String cleaned = raw.replaceAll("\\s+", " ").trim();
        int enIndex = cleaned.indexOf(" en:");
        String name, action;
        if (enIndex != -1) {
            name = cleaned.substring(0, enIndex).trim();
            action = cleaned.substring(enIndex + 4).trim(); // 去掉 " en:"
        } else {
            name = cleaned;
            action = "";
        }
        action = action.replace("=", " = ");
        String label = name + "\\nentry: " + action;
        return new StateLabel(name, label);
    }

    static class StateLabel {
        String name;
        String label;
        StateLabel(String name, String label) { this.name = name; this.label = label; }
    }

    /** 生成 DOT 文件 */
    private static void generateDotFile(String dotFilePath) {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(dotFilePath))) {
            writer.write("digraph G {\n");
            writer.write("  rankdir=LR;\n");
            writer.write("  forcelabels=true;\n");
            writer.write("  splines=polyline;\n");
            double[] spacing = computeGraphSpacing();
            writer.write(String.format(Locale.US, "  ranksep=%.2f;\n", spacing[0]));
            writer.write(String.format(Locale.US, "  nodesep=%.2f;\n", spacing[1]));
            writer.write("  node [fontname=\"Helvetica\", fontsize=10];\n");
            writer.write("  edge [fontname=\"Helvetica\", fontsize=8];\n\n");

            writer.write("  \"__initial__\" [shape=point, width=0.1, height=0.1];\n\n");

            for (NodeInfo info : nodeMap.values()) {
                StringBuilder attrs = new StringBuilder();

                if (info.widthPx != null && info.heightPx != null) {
                    double wIn = info.widthPx / 96.0;
                    double hIn = info.heightPx / 96.0;
                    attrs.append(String.format(Locale.US, ", width=%.4f, height=%.4f, fixedsize=true", wIn, hIn));
                }

                if (info.fontSizePx != null) {
                    int fontSizePt = (int) Math.round(info.fontSizePx / PT_TO_PX);
                    attrs.append(String.format(Locale.US, ", fontsize=%d", fontSizePt));
                }

                if (info.isState) {
                    writer.write(String.format(
                            "  \"%s\" [shape=box, style=rounded, style=filled, fillcolor=lightblue, label=\"%s\"%s];\n",
                            escapeDotId(info.displayId), escapeDotString(info.label), attrs));
                } else {
                    writer.write(String.format(
                            "  \"%s\" [shape=circle, style=filled, fillcolor=white, label=\"%s\"%s];\n",
                            escapeDotId(info.displayId), escapeDotString(info.label), attrs));
                }
            }
            writer.write("\n");

            for (Edge e : edges) {
                String src = e.sourceDisplayId;
                String dst = e.targetDisplayId;
                String exec = e.execOrder;
                String cond = e.condition;

                String label;
                if (cond.isEmpty()) {
                    label = exec;
                } else {
                    label = exec.isEmpty() ? cond : exec + "\\n[" + cond + "]";
                }

                if (label.isEmpty()) {
                    writer.write(String.format("  \"%s\" -> \"%s\";\n",
                            escapeDotId(src), escapeDotId(dst)));
                } else {
                    writer.write(String.format("  \"%s\" -> \"%s\" [xlabel=\"%s\"];\n",
                            escapeDotId(src), escapeDotId(dst), escapeDotString(label)));
                }
            }

            writer.write("}\n");
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static double[] parsePositionValues(String pos) {
        if (pos == null) {
            return null;
        }

        String text = pos.trim();
        if (text.startsWith("[")) {
            text = text.substring(1);
        }
        if (text.endsWith("]")) {
            text = text.substring(0, text.length() - 1);
        }

        String[] parts = text.split("\\s+");
        List<Double> values = new ArrayList<>();
        for (String part : parts) {
            try {
                values.add(Double.parseDouble(part));
            } catch (NumberFormatException ignored) {
            }
        }

        if (values.isEmpty()) {
            return null;
        }

        double[] result = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
    }

    /* ---------- 辅助方法 ---------- */
    private static double[] computeGraphSpacing() {
        double maxLabelWidthPx = 0.0;
        double maxLabelHeightPx = 0.0;

        for (Edge e : edges) {
            String label;
            if (e.condition == null || e.condition.isEmpty()) {
                label = e.execOrder == null ? "" : e.execOrder;
            } else {
                label = (e.execOrder == null || e.execOrder.isEmpty())
                        ? e.condition
                        : e.execOrder + "\n[" + e.condition + "]";
            }

            if (label.isEmpty()) {
                continue;
            }

            double[] size = estimateEdgeLabelSize(label);
            maxLabelWidthPx = Math.max(maxLabelWidthPx, size[0]);
            maxLabelHeightPx = Math.max(maxLabelHeightPx, size[1]);
        }

        double ranksep = clampInches(maxLabelWidthPx / 96.0 + 1.2, 1.8, 6.0);
        double nodesep = clampInches(maxLabelHeightPx / 96.0 + 0.6, 0.8, 3.0);
        return new double[]{ranksep, nodesep};
    }

    private static double[] estimateEdgeLabelSize(String label) {
        String[] lines = label.split("\\n", -1);
        int maxChars = 0;
        for (String line : lines) {
            maxChars = Math.max(maxChars, line.length());
        }

        double charWidthPx = 7.2;
        double lineHeightPx = 16.0;
        double padX = 10.0;
        double padY = 6.0;

        double width = maxChars * charWidthPx + padX * 2.0;
        double height = lines.length * lineHeightPx + padY * 2.0;
        return new double[]{width, height};
    }

    private static double clampInches(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static Element getFirstChildElementByTagName(Element parent, String tagName) {
        NodeList list = parent.getElementsByTagName(tagName);
        return list.getLength() > 0 ? (Element) list.item(0) : null;
    }

    private static String getChildElementValue(Element parent, String childTag,
                                                String attrName, String attrValue) {
        NodeList children = parent.getElementsByTagName(childTag);
        for (int i = 0; i < children.getLength(); i++) {
            Element elem = (Element) children.item(i);
            if (attrValue.equals(elem.getAttribute(attrName))) {
                return elem.getTextContent().trim();
            }
        }
        return null;
    }

    private static String escapeDotString(String s) {
        if (s == null) return "";
        return s.replace("\"", "\\\"");
    }

    private static String escapeDotId(String s) {
        if (s == null) return "";
        return s.replace("\"", "\\\"");
    }
}