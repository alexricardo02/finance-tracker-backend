package com.example.service;

import com.example.models.Category;
import com.example.models.Expense;
import com.example.models.Income;
import com.example.models.PaymentMethod;
import com.example.models.User;
import com.example.repository.ExpenseRepository;
import com.example.repository.IncomeRepository;
import com.example.repository.UserRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.util.DefaultTempFileCreationStrategy;
import org.apache.poi.util.TempFile;
import org.apache.poi.util.TempFileCreationStrategy;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// WHY LENIENT: userRepository.findByUsername() is stubbed once in @BeforeEach and is
// consumed by every test via ExportService.buildRows(). Mockito strict mode cannot
// always detect @BeforeEach stubs that are consumed per-test when the stub is set up
// before the test method runs, so we relax strictness only for this shared-stub class.
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ExportServiceXlsxPdfTest {

    @Mock private IncomeRepository incomeRepository;
    @Mock private ExpenseRepository expenseRepository;
    @Mock private UserRepository userRepository;

    @InjectMocks private ExportService exportService;

    private User user;

    @BeforeEach
    void setUp() {
        user = new User("john", "john@test.com", "hash", new Date());
        user.setUser_id(1);
        user.setPrimaryCurrency("USD");
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
    }

    private Income buildIncome() {
        Category category = new Category("Salary", "income", user);
        Income income = new Income();
        income.setIncomeId(1);
        income.setAmount(new BigDecimal("1200.0"));
        income.setCurrency("USD");
        income.setDate(LocalDate.of(2026, 7, 10));
        income.setCategory(category);
        income.setDescription("July paycheck");
        income.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        income.setAmountPrimaryCurrency(new BigDecimal("1200.0"));
        return income;
    }

    private Expense buildExpense() {
        Category category = new Category("Food", "expense", user);
        Expense expense = new Expense();
        expense.setExpenseID(2);
        expense.setExpenseAmount(new BigDecimal("45.5"));
        expense.setCurrency("USD");
        expense.setExpenseDate(LocalDate.of(2026, 7, 12));
        expense.setCategory(category);
        expense.setExpenseDescription("Groceries");
        expense.setPaymentMethod(PaymentMethod.CASH);
        expense.setAmountPrimaryCurrency(new BigDecimal("45.5"));
        return expense;
    }

    // ---------- XLSX ----------

    @Test
    void export_xlsx_hasHeaderRowWithExpectedColumns() throws Exception {
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of(buildIncome()));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of());

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "INCOME");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Transactions");
            Row header = sheet.getRow(0);

            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Date");
            assertThat(header.getCell(1).getStringCellValue()).isEqualTo("Type");
            assertThat(header.getCell(5).getStringCellValue()).isEqualTo("Amount");
        }
    }

    @Test
    void export_xlsx_dataRow_matchesIncomeValues() throws Exception {
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of(buildIncome()));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of());

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "INCOME");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Transactions");
            Row dataRow = sheet.getRow(1);

            assertThat(dataRow.getCell(0).getStringCellValue()).isEqualTo("2026-07-10");
            assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("INCOME");
            assertThat(dataRow.getCell(2).getStringCellValue()).isEqualTo("Salary");
            assertThat(dataRow.getCell(3).getStringCellValue()).isEqualTo("July paycheck");
            assertThat(dataRow.getCell(5).getNumericCellValue()).isEqualTo(1200.0);
        }
    }

    @Test
    void export_xlsx_expenseWithNullDescription_writesEmptyCell_doesNotThrow() throws Exception {
        Expense expense = buildExpense();
        expense.setExpenseDescription(null);
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of());
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(expense));

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "EXPENSE");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Transactions");
            Cell descCell = sheet.getRow(1).getCell(3);
            assertThat(descCell.getStringCellValue()).isEmpty();
        }
    }

    @Test
    void export_xlsx_multipleRows_rowCountMatchesTransactionCount() throws Exception {
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of(buildIncome()));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(buildExpense()));

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "ALL");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Transactions");
            // header (row 0) + 2 data rows
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
        }
    }

    @Test
    void export_xlsx_allColumns_keepValuesTypesAndHeaderStyle() throws Exception {
        Income income = buildIncome();
        income.setAmount(new BigDecimal("1200.1234"));
        income.setCurrency("EUR");
        Expense bare = buildExpense();
        bare.setCategory(null);
        bare.setPaymentMethod(null);
        bare.setAmountPrimaryCurrency(null);
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of(income));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(bare));

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "ALL");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(1);
            Sheet sheet = workbook.getSheet("Transactions");
            assertThat(cells(sheet.getRow(0))).containsExactly("Date", "Type", "Category", "Description",
                    "Payment Method", "Amount", "Currency", "Amount (Primary)", "Primary Currency");
            assertThat(cells(sheet.getRow(1))).containsExactly("2026-07-12", "EXPENSE", "Uncategorized", "Groceries",
                    "", 45.5, "USD", 0.0, "USD");
            assertThat(cells(sheet.getRow(2))).containsExactly("2026-07-10", "INCOME", "Salary", "July paycheck",
                    "BANK_TRANSFER", 1200.1234, "EUR", 1200.0, "USD");
            sheet.getRow(0).forEach(cell -> assertThat(isBold(workbook, cell)).isTrue());
            sheet.getRow(1).forEach(cell -> assertThat(isBold(workbook, cell)).isFalse());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"  spaces around  ", "two\nlines", "tab\there", "Pizza \uD83C\uDF55 night",
            "<b>\"R&D\"</b>", "=1+1", "ma\u00F1ana 5 \u20AC"})
    void export_xlsx_unusualText_isKeptAsTyped(String text) throws Exception {
        Expense expense = buildExpense();
        expense.setExpenseDescription(text);
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(expense));

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "EXPENSE");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            assertThat(cells(workbook.getSheet("Transactions").getRow(1)).get(3)).isEqualTo(text);
        }
    }

    @Test
    void export_xlsx_moreRowsThanTheWindow_keepsAllOfThemInOrder() throws Exception {
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(numberedExpenses(1000));

        byte[] result = exportService.export("john", "xlsx", null, null, null, null, "EXPENSE");

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(result))) {
            Sheet sheet = workbook.getSheet("Transactions");
            assertThat(sheet.getLastRowNum()).isEqualTo(1000);
            assertThat(IntStream.rangeClosed(1, 1000).mapToObj(i -> cells(sheet.getRow(i)).get(3)))
                    .containsExactlyElementsOf(IntStream.range(0, 1000).mapToObj(i -> "expense " + i).toList());
        }
    }

    @Test
    void export_xlsx_columnWidths_doNotDependOnTheContent() throws Exception {
        Expense wide = buildExpense();
        wide.setExpenseDescription("x".repeat(255));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(buildExpense()), List.of(wide));

        List<Integer> narrowWidths = columnWidths(exportService.export("john", "xlsx", null, null, null, null, "EXPENSE"));
        List<Integer> wideWidths = columnWidths(exportService.export("john", "xlsx", null, null, null, null, "EXPENSE"));

        assertThat(wideWidths).isEqualTo(narrowWidths);
        // Eight characters is the default, which would cut off a date.
        assertThat(narrowWidths).hasSize(9).allMatch(width -> width >= 10 * 256);
    }

    @Test
    void export_xlsx_finished_deletesItsTemporaryFiles(@TempDir File directory) throws Exception {
        List<File> created = recordTemporaryFiles(directory);
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(numberedExpenses(1000));

        exportService.export("john", "xlsx", null, null, null, null, "EXPENSE");

        assertThat(created).isNotEmpty();
        assertThat(directory).isEmptyDirectory();
    }

    @Test
    void export_xlsx_failsHalfway_deletesItsTemporaryFiles(@TempDir File directory) throws Exception {
        List<File> created = recordTemporaryFiles(directory);
        List<Expense> expenses = numberedExpenses(1000);
        expenses.get(900).setExpenseAmount(null);
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(expenses);

        assertThatThrownBy(() -> exportService.export("john", "xlsx", null, null, null, null, "EXPENSE"))
                .isInstanceOf(NullPointerException.class);

        assertThat(created).isNotEmpty();
        assertThat(directory).isEmptyDirectory();
    }

    @AfterEach
    void restoreTemporaryFiles() {
        TempFile.setTempFileCreationStrategy(new DefaultTempFileCreationStrategy());
    }

    private static List<File> recordTemporaryFiles(File directory) {
        List<File> created = new ArrayList<>();
        TempFile.setTempFileCreationStrategy(new TempFileCreationStrategy() {
            @Override
            public File createTempFile(String prefix, String suffix) throws IOException {
                File file = File.createTempFile(prefix, suffix, directory);
                created.add(file);
                return file;
            }

            @Override
            public File createTempDirectory(String prefix) {
                throw new UnsupportedOperationException();
            }
        });
        return created;
    }

    private List<Expense> numberedExpenses(int count) {
        return IntStream.range(0, count).mapToObj(i -> {
            Expense expense = buildExpense();
            expense.setExpenseDescription("expense " + i);
            return expense;
        }).toList();
    }

    private static List<Object> cells(Row row) {
        List<Object> values = new ArrayList<>();
        row.forEach(cell -> values.add(cell.getCellType() == CellType.NUMERIC
                ? (Object) cell.getNumericCellValue() : cell.getStringCellValue()));
        return values;
    }

    private static boolean isBold(XSSFWorkbook workbook, Cell cell) {
        return workbook.getFontAt(cell.getCellStyle().getFontIndex()).getBold();
    }

    private static List<Integer> columnWidths(byte[] xlsx) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getSheet("Transactions");
            return IntStream.range(0, sheet.getRow(0).getLastCellNum()).mapToObj(sheet::getColumnWidth).toList();
        }
    }

    // ---------- PDF ----------

    @Test
    void export_pdf_containsTitleAndTransactionData() throws Exception {
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of(buildIncome()));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of());

        byte[] result = exportService.export("john", "pdf", null, null, null, null, "INCOME");

        try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(result)) {
            String text = new PDFTextStripper().getText(document);

            assertThat(text).contains("Transactions Report");
            assertThat(text).contains("2026-07-10");
            assertThat(text).contains("INCOME");
            assertThat(document.getNumberOfPages()).isEqualTo(1);
        }
    }

    @Test
    void export_pdf_longDescription_isTruncatedWithEllipsis() throws Exception {
        Expense expense = buildExpense();
        expense.setExpenseDescription("This is an extremely long description that must be truncated for the PDF layout");
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of());
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(expense));

        byte[] result = exportService.export("john", "pdf", null, null, null, null, "EXPENSE");

        try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(result)) {
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("…");
            assertThat(text).doesNotContain("This is an extremely long description that must be truncated for the PDF layout");
        }
    }

    private String pdfWith(String categoryName, String description) throws Exception {
        Expense expense = buildExpense();
        expense.setCategory(new Category(categoryName, "expense", user));
        expense.setExpenseDescription(description);
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of(expense));

        byte[] result = exportService.export("john", "pdf", null, null, null, null, "EXPENSE");
        try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(result)) {
            return new PDFTextStripper().getText(document);
        }
    }

    static Stream<Arguments> textTheFontCannotEncode() {
        return Stream.of(
                arguments("Pizza \uD83C\uDF55 night", "Pizza ? night"),
                arguments("rent\nJuly\r\nflat\t2", "rent July flat 2"),
                // One family emoji is three code points joined by invisible characters.
                arguments("a\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67b", "a???b"),
                arguments("\u5BFF\u53F8", "??"),
                // An accent stored as a separate character is still a letter the font has.
                arguments("cafe\u0301", "caf\u00E9"),
                arguments("ma\u00F1ana 5 \u20AC", "ma\u00F1ana 5 \u20AC"));
    }

    @ParameterizedTest
    @MethodSource("textTheFontCannotEncode")
    void export_pdf_unsupportedCharacters_areReplacedInsteadOfBreakingTheExport(String text, String printed) throws Exception {
        assertThat(pdfWith("Food", text)).contains("Food " + printed + " CASH");
        assertThat(pdfWith(text, "lunch")).contains("EXPENSE " + printed + " lunch");
    }

    @Test
    void export_pdf_emojiAtTheTruncationPoint_isNotSplit() throws Exception {
        assertThat(pdfWith("Food", "x".repeat(26) + "\uD83C\uDF55 and more")).contains("x".repeat(26) + "?\u2026");
    }

    @Test
    void export_pdf_emptyTransactions_stillProducesValidSinglePageDocument() throws Exception {
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of());
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of());

        byte[] result = exportService.export("john", "pdf", null, null, null, null, "ALL");

        try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(result)) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("Date").contains("Type").contains("Amount");
        }
    }

    @Test
    void export_unknownFormat_defaultsToCsv() throws Exception {
        when(incomeRepository.findAll(any(Specification.class))).thenReturn(List.of(buildIncome()));
        when(expenseRepository.findAll(any(Specification.class))).thenReturn(List.of());

        byte[] result = exportService.export("john", "unknownformat", null, null, null, null, "INCOME");
        String content = new String(result, java.nio.charset.StandardCharsets.UTF_8);

        assertThat(content).startsWith("Date,Type,Category");
    }
}
