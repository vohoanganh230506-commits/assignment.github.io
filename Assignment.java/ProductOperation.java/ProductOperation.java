import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.chart.*;
import javafx.scene.image.WritableImage;
import org.json.JSONObject;

import javax.imageio.ImageIO;
import java.io.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

/**
 * Handles product data operations and product statistical charts.
 */
public class ProductOperation {
    private static ProductOperation instance;

    private static final String PRODUCT_FILE_PATH = "data/products.txt";
    private static final String RAW_DATA_DIR = "data/product_raw";
    private static final String FIGURE_DIR = "data/figure";

    private boolean fxInitialized = false;

    private ProductOperation() {
        ensureDirectoryExists("data");
        ensureDirectoryExists(FIGURE_DIR);
    }

    public static synchronized ProductOperation getInstance() {
        if (instance == null) {
            instance = new ProductOperation();
        }
        return instance;
    }

    private void ensureDirectoryExists(String path) {
        File directory = new File(path);
        if (!directory.exists() && !directory.mkdirs()) {
            IOInterface.getInstance().printErrorMessage(
                    "ProductOperation.ensureDirectoryExists", "Cannot create directory: " + path);
        }
    }

    private void reportError(String source, Exception error) {
        IOInterface.getInstance().printErrorMessage(source, error.getMessage());
    }

    private List<Product> loadAllProducts() {
        List<Product> products = new ArrayList<>();
        File file = new File(PRODUCT_FILE_PATH);

        if (!file.exists()) {
            return products;
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    Product product = parseProductFromJson(line);
                    if (product != null) {
                        products.add(product);
                    }
                }
            }
        } catch (IOException e) {
            reportError("ProductOperation.loadAllProducts", e);
        }

        return products;
    }

    private boolean saveAllProducts(List<Product> products) {
        ensureDirectoryExists("data");

        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(PRODUCT_FILE_PATH), "UTF-8"))) {
            for (Product product : products) {
                writer.write(product.toString());
                writer.newLine();
            }
            return true;
        } catch (IOException e) {
            reportError("ProductOperation.saveAllProducts", e);
            return false;
        }
    }

    private Product parseProductFromJson(String jsonLine) {
        try {
            JSONObject obj = new JSONObject(jsonLine);
            String proId = obj.optString("pro_id", "");
            String proModel = obj.optString("pro_model", "");
            String proCategory = obj.optString("pro_category", "");
            String proName = obj.optString("pro_name", "");
            double currentPrice = Double.parseDouble(obj.optString("pro_current_price", "0.0"));
            double rawPrice = Double.parseDouble(obj.optString("pro_raw_price", "0.0"));
            double discount = Double.parseDouble(obj.optString("pro_discount", "0.0"));
            int likesCount = Integer.parseInt(obj.optString("pro_likes_count", "0"));

            return new Product(proId, proModel, proCategory, proName,
                    currentPrice, rawPrice, discount, likesCount);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Returns raw CSV/TXT files from data/product_raw. If that folder has no
     * supported files, it also checks the data folder for compatibility with
     * projects that store their source files directly in data/.
     */
    private File[] getRawDataFiles() {
        File rawDirectory = new File(RAW_DATA_DIR);
        File[] files = listDataFiles(rawDirectory);

        if (files == null || files.length == 0) {
            files = listDataFiles(new File("data"));
        }

        return files == null ? new File[0] : files;
    }

    private File[] listDataFiles(File directory) {
        return directory.listFiles((folder, name) -> {
            String lowerName = name.toLowerCase(Locale.ROOT);
            return lowerName.endsWith(".csv") || lowerName.endsWith(".txt");
        });
    }

    private String cleanCsvValue(String value) {
        String result = value.trim();
        if (result.length() >= 2 && result.startsWith("\"") && result.endsWith("\"")) {
            result = result.substring(1, result.length() - 1);
        }
        return result.replace("\"\"", "\"");
    }

    private Product parseProductFromCsv(String line) {
        String[] columns = line.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", -1);

        if (columns.length < 8) {
            return null;
        }

        String proId = cleanCsvValue(columns[0]);
        String proModel = cleanCsvValue(columns[1]);
        String proCategory = cleanCsvValue(columns[2]);
        String proName = cleanCsvValue(columns[3]);
        double currentPrice = Double.parseDouble(cleanCsvValue(columns[4]));
        double rawPrice = Double.parseDouble(cleanCsvValue(columns[5]));
        double discount = Double.parseDouble(cleanCsvValue(columns[6]));
        int likesCount = Integer.parseInt(cleanCsvValue(columns[7]));

        if (proId.isEmpty()) {
            return null;
        }

        return new Product(proId, proModel, proCategory, proName,
                currentPrice, rawPrice, discount, likesCount);
    }

    public void extractProductsFromFiles() {
        List<Product> products = loadAllProducts();
        Set<String> seenIds = new HashSet<>();

        for (Product product : products) {
            seenIds.add(product.getProId());
        }

        File[] files = getRawDataFiles();

        for (File file : files) {
            String fileName = file.getName().toLowerCase(Locale.ROOT);
            if (fileName.equals("products.txt") || fileName.equals("users.txt")
                    || fileName.equals("orders.txt")) {
                continue;
            }

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
                String line;
                boolean firstLine = true;
                int lineNumber = 0;

                while ((line = reader.readLine()) != null) {
                    lineNumber++;
                    line = line.trim();
                    if (line.isEmpty()) {
                        continue;
                    }

                    if (firstLine) {
                        firstLine = false;
                        String lowerLine = line.toLowerCase(Locale.ROOT);
                        if (lowerLine.contains("pro_id") || lowerLine.contains("product_id")) {
                            continue;
                        }
                    }

                    Product product;
                    try {
                        if (line.startsWith("{")) {
                            product = parseProductFromJson(line);
                        } else {
                            product = parseProductFromCsv(line);
                        }
                    } catch (RuntimeException e) {
                        product = null;
                    }

                    if (product == null) {
                        IOInterface.getInstance().printErrorMessage(
                                "ProductOperation.extractProductsFromFiles",
                                "Skipped invalid row " + lineNumber + " in " + file.getName());
                        continue;
                    }

                    if (!seenIds.contains(product.getProId())) {
                        products.add(product);
                        seenIds.add(product.getProId());
                    }
                }
            } catch (IOException e) {
                reportError("ProductOperation.extractProductsFromFiles: " + file.getName(), e);
            }
        }

        saveAllProducts(products);
    }

    public ProductListResult getProductList(int pageNumber) {
        List<Product> allProducts = loadAllProducts();
        int pageSize = 10;
        int totalItems = allProducts.size();
        int totalPages = (int) Math.ceil((double) totalItems / pageSize);

        if (totalPages == 0) {
            return new ProductListResult(new ArrayList<>(), 1, 0);
        }

        if (pageNumber < 1) {
            pageNumber = 1;
        } else if (pageNumber > totalPages) {
            pageNumber = totalPages;
        }

        int startIndex = (pageNumber - 1) * pageSize;
        int endIndex = Math.min(startIndex + pageSize, totalItems);
        List<Product> pageProducts = new ArrayList<>(allProducts.subList(startIndex, endIndex));

        return new ProductListResult(pageProducts, pageNumber, totalPages);
    }

    public boolean deleteProduct(String productId) {
        if (productId == null || productId.trim().isEmpty()) {
            return false;
        }

        List<Product> products = loadAllProducts();
        String id = productId.trim();
        boolean removed = products.removeIf(product -> id.equals(product.getProId()));

        if (!removed) {
            return false;
        }

        return saveAllProducts(products);
    }

    public List<Product> getProductListByKeyword(String keyword) {
        List<Product> result = new ArrayList<>();
        if (keyword == null) {
            return result;
        }

        String searchWord = keyword.trim().toLowerCase(Locale.ROOT);
        for (Product product : loadAllProducts()) {
            String name = product.getProName();
            if (name != null && name.toLowerCase(Locale.ROOT).contains(searchWord)) {
                result.add(product);
            }
        }

        return result;
    }

    public Product getProductById(String productId) {
        if (productId == null || productId.trim().isEmpty()) {
            return null;
        }

        String id = productId.trim();
        for (Product product : loadAllProducts()) {
            if (id.equals(product.getProId())) {
                return product;
            }
        }

        return null;
    }

    private synchronized void initJavaFX() {
        if (fxInitialized) {
            return;
        }

        try {
            Platform.startup(() -> Platform.setImplicitExit(false));
        } catch (IllegalStateException e) {
            Platform.runLater(() -> Platform.setImplicitExit(false));
        }

        fxInitialized = true;
    }

    private void saveChartAsPng(String fileName, Supplier<Chart> chartFactory) {
        try {
            initJavaFX();
        } catch (RuntimeException e) {
            reportError("ProductOperation.saveChartAsPng", e);
            return;
        }

        Runnable saveTask = () -> {
            try {
                Chart chart = chartFactory.get();
                chart.setAnimated(false);

                Scene scene = new Scene(chart, 800, 600);
                chart.resize(800, 600);
                chart.applyCss();
                chart.layout();

                WritableImage image = scene.snapshot(null);
                File outputFile = new File(FIGURE_DIR + File.separator + fileName);
                ensureDirectoryExists(FIGURE_DIR);

                boolean saved = ImageIO.write(
                        SwingFXUtils.fromFXImage(image, null), "png", outputFile);
                if (!saved) {
                    throw new IOException("No PNG writer is available.");
                }
            } catch (Exception e) {
                reportError("ProductOperation.saveChartAsPng", e);
            }
        };

        if (Platform.isFxApplicationThread()) {
            saveTask.run();
        } else {
            CountDownLatch latch = new CountDownLatch(1);
            Platform.runLater(() -> {
                try {
                    saveTask.run();
                } finally {
                    latch.countDown();
                }
            });

            try {
                latch.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                reportError("ProductOperation.saveChartAsPng", e);
            }
        }
    }

    public void generateCategoryFigure() {
        Map<String, Integer> categoryCounts = new HashMap<>();
        for (Product product : loadAllProducts()) {
            String category = product.getProCategory();
            if (category == null || category.trim().isEmpty()) {
                category = "Unknown";
            }
            categoryCounts.put(category,
                    categoryCounts.getOrDefault(category, 0) + 1);
        }

        List<Map.Entry<String, Integer>> sortedList =
                new ArrayList<>(categoryCounts.entrySet());
        sortedList.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        saveChartAsPng("category_figure.png", () -> {
            CategoryAxis xAxis = new CategoryAxis();
            xAxis.setLabel("Category");
            NumberAxis yAxis = new NumberAxis();
            yAxis.setLabel("Total Products");

            BarChart<String, Number> chart = new BarChart<>(xAxis, yAxis);
            chart.setTitle("Total Number of Products by Category");
            chart.setLegendVisible(false);

            XYChart.Series<String, Number> series = new XYChart.Series<>();
            for (Map.Entry<String, Integer> entry : sortedList) {
                series.getData().add(new XYChart.Data<>(entry.getKey(), entry.getValue()));
            }
            chart.getData().add(series);
            return chart;
        });
    }

    public void generateDiscountFigure() {
        int lessThan30 = 0;
        int between30And60 = 0;
        int greaterThan60 = 0;

        for (Product product : loadAllProducts()) {
            double discount = product.getProDiscount();
            if (discount < 30.0) {
                lessThan30++;
            } else if (discount <= 60.0) {
                between30And60++;
            } else {
                greaterThan60++;
            }
        }

        final int low = lessThan30;
        final int middle = between30And60;
        final int high = greaterThan60;

        saveChartAsPng("discount_figure.png", () -> {
            PieChart chart = new PieChart();
            chart.setTitle("Product Discount Distribution");
            chart.getData().add(new PieChart.Data("< 30%", low));
            chart.getData().add(new PieChart.Data("30% - 60%", middle));
            chart.getData().add(new PieChart.Data("> 60%", high));
            return chart;
        });
    }

    public void generateLikesCountFigure() {
        Map<String, Integer> categoryLikes = new HashMap<>();
        for (Product product : loadAllProducts()) {
            String category = product.getProCategory();
            if (category == null || category.trim().isEmpty()) {
                category = "Unknown";
            }
            categoryLikes.put(category,
                    categoryLikes.getOrDefault(category, 0) + product.getProLikesCount());
        }

        List<Map.Entry<String, Integer>> sortedList =
                new ArrayList<>(categoryLikes.entrySet());
        sortedList.sort(Map.Entry.comparingByValue());

        saveChartAsPng("likes_count_figure.png", () -> {
            CategoryAxis xAxis = new CategoryAxis();
            xAxis.setLabel("Category");
            NumberAxis yAxis = new NumberAxis();
            yAxis.setLabel("Total Likes Count");

            BarChart<String, Number> chart = new BarChart<>(xAxis, yAxis);
            chart.setTitle("Sum of Likes Count by Category");
            chart.setLegendVisible(false);

            XYChart.Series<String, Number> series = new XYChart.Series<>();
            for (Map.Entry<String, Integer> entry : sortedList) {
                series.getData().add(new XYChart.Data<>(entry.getKey(), entry.getValue()));
            }
            chart.getData().add(series);
            return chart;
        });
    }

    public void generateDiscountLikesCountFigure() {
        List<Product> products = loadAllProducts();

        saveChartAsPng("discount_likes_count_figure.png", () -> {
            NumberAxis xAxis = new NumberAxis();
            xAxis.setLabel("Discount (%)");
            NumberAxis yAxis = new NumberAxis();
            yAxis.setLabel("Likes Count");

            ScatterChart<Number, Number> chart = new ScatterChart<>(xAxis, yAxis);
            chart.setTitle("Relationship Between Discount and Likes Count");
            chart.setLegendVisible(false);

            XYChart.Series<Number, Number> series = new XYChart.Series<>();
            for (Product product : products) {
                series.getData().add(new XYChart.Data<>(
                        product.getProDiscount(), product.getProLikesCount()));
            }
            chart.getData().add(series);
            return chart;
        });
    }

    /**
     * Shuts down JavaFX after the application has finished generating charts.
     * Call this once when the console application is about to exit.
     */
    public void shutdownJavaFX() {
        if (fxInitialized) {
            Platform.exit();
        }
    }

    public void deleteAllProducts() {
        saveAllProducts(new ArrayList<>());
    }
}
