package intelligentsearch;

import companyprofile.CompanyProfile;

import java.util.*;
import java.util.regex.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

import static companyprofile.CompanyProfile.*;

public class IntelligentJobSearch {

    static final Path CSV_FILE =
            Path.of("combined_jobs.csv");

    static final Path FOLLOW_FILE =
            Path.of("followed_companies.txt");

    static final Path HTML_FILE =
            Path.of("intelligent_search_results.html");

    static final List<Job> jobs = new ArrayList<>();

    static final Map<Integer, Job> jobMap =
            new HashMap<>();

    // Inverted index: title keyword -> job IDs

    static final Map<String, Set<Integer>> invertedIndex =
            new HashMap<>();

    static final Set<String> followedCompanies =
            new HashSet<>();

    static final Set<String> knownCompanies =
            new HashSet<>();

    static final Set<String> knownLocations =
            new HashSet<>();

    static final Map<String, String> provinces =
            Map.ofEntries(
                    Map.entry("ontario", "on"),
                    Map.entry("quebec", "qc"),
                    Map.entry("british columbia", "bc"),
                    Map.entry("alberta", "ab"),
                    Map.entry("manitoba", "mb"),
                    Map.entry("saskatchewan", "sk"),
                    Map.entry("nova scotia", "ns"),
                    Map.entry("new brunswick", "nb"),
                    Map.entry("prince edward island", "pe"),
                    Map.entry("newfoundland and labrador", "nl"),
                    Map.entry("yukon", "yt"),
                    Map.entry("nunavut", "nu"),
                    Map.entry("northwest territories", "nt")
            );

    record Job(
            int id,
            String title,
            String company,
            String location,
            String salary,
            String type,
            String mode,
            String posted,
            String link,
            String source
    ) {}

    record SearchResult(
            Job job,
            int score,
            List<String> reasons
    ) {}

    // Stores automatically extracted search criteria

    static class SearchQuery {

        String original = "";
        String title = "";
        String location = "";
        String company = "";
        String type = "";
        String mode = "";

        double minimumSalary = 0;
        double maximumSalary = Double.POSITIVE_INFINITY;

        boolean highestPaying = false;
        boolean lowestPaying = false;
        boolean followedOnly = false;

        List<String> warnings = new ArrayList<>();
    }

    static SearchQuery lastQuery;

    static List<SearchResult> lastResults =
            new ArrayList<>();

    // ==========================================
    // GENERAL UTILITIES
    // ==========================================

    static String ask(Scanner sc, String message) {

        System.out.print(message);

        return sc.nextLine().trim();
    }

    static Set<String> tokenize(String text) {

        Set<String> tokens = new HashSet<>();

        for (String word : normalize(text).split("\\s+")) {

            if (!word.isBlank()) {

                tokens.add(word);
            }
        }

        return tokens;
    }

    static boolean containsPhrase(
            String text, String phrase) {

        if (phrase.isBlank()) return false;

        return boyerMoore(
                " " + normalize(text) + " ",
                " " + normalize(phrase) + " "
        );
    }

    static String removePhrase(
            String text, String phrase) {

        if (phrase.isBlank()) return text;

        return text.replaceAll(
                "\\b" + Pattern.quote(phrase) + "\\b",
                " "
        ).replaceAll("\\s+", " ").trim();
    }

    // ==========================================
    // LOAD JOB DATASET
    // ==========================================

    static void loadJobs() throws IOException {

        List<List<String>> rows = readCSV(CSV_FILE);

        if (rows.isEmpty()) {

            throw new IOException("CSV file is empty.");
        }

        Map<String, Integer> cols =
                columns(rows.get(0));

        if (!cols.containsKey("job title")) {

            throw new IOException(
                    "Job Title column is missing."
            );
        }

        jobs.clear();
        jobMap.clear();
        knownCompanies.clear();
        knownLocations.clear();

        for (int i = 1; i < rows.size(); i++) {

            List<String> row = rows.get(i);

            String title =
                    field(row, cols, "job title");

            if (title.isBlank()) continue;

            Job job = new Job(
                    i,
                    title,
                    field(row, cols, "company"),
                    field(row, cols, "location"),
                    field(row, cols, "salary"),
                    field(row, cols, "job type"),
                    field(row, cols, "work mode"),
                    field(row, cols, "posted"),
                    field(row, cols, "job link"),
                    field(row, cols, "source")
            );

            jobs.add(job);
            jobMap.put(job.id(), job);

            // Build company vocabulary from actual data.

            if (!missing(job.company())) {

                knownCompanies.add(
                        normalize(job.company())
                );
            }

            // Build location vocabulary from actual data.

            if (!missing(job.location())) {

                knownLocations.add(
                        normalize(job.location())
                );

                for (String part :
                        job.location().split(",")) {

                    String location = normalize(part);

                    if (!location.isBlank()) {

                        knownLocations.add(location);
                    }
                }
            }
        }

        knownLocations.addAll(provinces.keySet());
        knownLocations.addAll(provinces.values());
        knownLocations.add("canada");

        System.out.println(
                "Total jobs loaded: " + jobs.size()
        );

        System.out.println(
                "Company vocabulary size: "
                + knownCompanies.size()
        );

        System.out.println(
                "Location vocabulary size: "
                + knownLocations.size()
        );
    }

    // ==========================================
    // LOAD FOLLOWED COMPANIES
    // ==========================================

    static void loadFollowedCompanies()
            throws IOException {

        followedCompanies.clear();

        if (Files.exists(FOLLOW_FILE)) {

            for (String line : Files.readAllLines(
                    FOLLOW_FILE,
                    StandardCharsets.UTF_8)) {

                String name = normalize(line);

                if (!name.isBlank()) {

                    followedCompanies.add(name);
                }
            }
        }
    }

    // ==========================================
    // BUILD INVERTED INDEX
    // ==========================================

    static void buildInvertedIndex() {

        invertedIndex.clear();

        for (Job job : jobs) {

            for (String word : tokenize(
                    canonicalTitle(job.title()))) {

                invertedIndex.computeIfAbsent(
                        word, k -> new HashSet<>()
                ).add(job.id());
            }
        }

        System.out.println(
                "Job title inverted index created."
        );

        System.out.println(
                "Indexed keywords: "
                + invertedIndex.size()
        );
    }

    // ==========================================
    // TITLE SYNONYM NORMALIZATION
    // ==========================================

    static String canonicalTitle(String text) {

        String title = normalize(text);

        title = title.replaceAll(
                "\\bcyber security\\b", "cybersecurity"
        );

        title = title.replaceAll(
                "\\bsoftware engineers?\\b",
                "software developer"
        );

        title = title.replaceAll(
                "\\bprogrammers?\\b", "developer"
        );

        title = title.replaceAll(
                "\\bdevelopers\\b", "developer"
        );

        title = title.replaceAll(
                "\\banalysts\\b", "analyst"
        );

        title = title.replaceAll(
                "\\bengineers\\b", "engineer"
        );

        title = title.replaceAll(
                "\\bscientists\\b", "scientist"
        );

        title = title.replaceAll(
                "\\bfront end\\b", "frontend"
        );

        title = title.replaceAll(
                "\\bback end\\b", "backend"
        );

        title = title.replaceAll(
                "\\bfullstack\\b", "full stack"
        );

        title = title.replaceAll(
                "\\bquality assurance\\b", "qa"
        );

        title = title.replaceAll(
                "\\bartificial intelligence\\b", "ai"
        );

        title = title.replaceAll(
                "\\bmachine learning\\b", "ml"
        );

        return title.replaceAll("\\s+", " ").trim();
    }

    // ==========================================
    // SALARY EXTRACTION FROM NATURAL LANGUAGE
    // ==========================================

    static final String AMOUNT =
            "\\$?\\s*(\\d[\\d,]*(?:\\.\\d+)?)"
            + "\\s*(k|thousand)?";

    static double parseAmount(
            String number, String unit) {

        double value = Double.parseDouble(
                number.replace(",", "")
        );

        if (unit != null) {

            value *= 1000;
        }

        return value;
    }

    static double salaryMultiplier(String query) {

        if (query.matches(
                ".*(?:per hour|an hour|hourly|/hr|/hour).*")) {

            return 40 * 52;
        }

        if (query.matches(
                ".*(?:per month|monthly|/month).*")) {

            return 12;
        }

        if (query.matches(
                ".*(?:per week|weekly|/week).*")) {

            return 52;
        }

        if (query.matches(
                ".*(?:per day|daily|/day).*")) {

            return 260;
        }

        return 1;
    }

    static String extractSalary(
            String text, SearchQuery query) {

        double multiplier = salaryMultiplier(text);

        // Example: between $70,000 and $100,000

        Pattern rangePattern = Pattern.compile(
                "\\bbetween\\s+" + AMOUNT
                + "\\s+and\\s+" + AMOUNT
        );

        Matcher range = rangePattern.matcher(text);

        if (!range.find()) {

            // Example: $70k to $100k

            rangePattern = Pattern.compile(
                    AMOUNT + "\\s*(?:to|[-–—])\\s*"
                    + AMOUNT
            );

            range = rangePattern.matcher(text);
        } else {

            range.reset();
        }

        if (range.find()) {

            double first = parseAmount(
                    range.group(1), range.group(2)
            );

            double second = parseAmount(
                    range.group(3), range.group(4)
            );

            query.minimumSalary =
                    Math.min(first, second) * multiplier;

            query.maximumSalary =
                    Math.max(first, second) * multiplier;

            return range.replaceFirst(" ");
        }

        // Example: at least $90,000 / above 90k

        Pattern minimumPattern = Pattern.compile(
                "\\b(?:at least|above|over|more than"
                + "|greater than|minimum(?: of)?"
                + "|starting at|from)\\s+"
                + AMOUNT
        );

        Matcher minimum = minimumPattern.matcher(text);

        if (minimum.find()) {

            query.minimumSalary = parseAmount(
                    minimum.group(1),
                    minimum.group(2)
            ) * multiplier;

            text = minimum.replaceFirst(" ");
        }

        // Example: below $120,000 / up to 120k

        Pattern maximumPattern = Pattern.compile(
                "\\b(?:at most|below|under|less than"
                + "|up to|maximum(?: of)?)\\s+"
                + AMOUNT
        );

        Matcher maximum = maximumPattern.matcher(text);

        if (maximum.find()) {

            query.maximumSalary = parseAmount(
                    maximum.group(1),
                    maximum.group(2)
            ) * multiplier;

            text = maximum.replaceFirst(" ");
        }

        // Example: paying $90k+

        Pattern plusPattern = Pattern.compile(
                AMOUNT + "\\s*\\+"
        );

        Matcher plus = plusPattern.matcher(text);

        if (plus.find()) {

            query.minimumSalary = parseAmount(
                    plus.group(1),
                    plus.group(2)
            ) * multiplier;

            text = plus.replaceFirst(" ");
        }

        // Example: paying $90,000

        if (query.minimumSalary == 0
                && Double.isInfinite(query.maximumSalary)) {

            Pattern payingPattern = Pattern.compile(
                    "\\b(?:paying|salary(?: of)?|earning)"
                    + "\\s+" + AMOUNT
            );

            Matcher paying = payingPattern.matcher(text);

            if (paying.find()) {

                query.minimumSalary = parseAmount(
                        paying.group(1),
                        paying.group(2)
                ) * multiplier;

                text = paying.replaceFirst(" ");
            }
        }

        return text;
    }

    // ==========================================
    // EXTRACT COMPANY OR LOCATION
    // ==========================================

    static String extractKnownEntity(
            String text,
            Set<String> vocabulary,
            String... markers) {

        List<String> entities =
                new ArrayList<>(vocabulary);

        // Prefer the longest matching entity.

        quickSort(
                entities, 0, entities.size() - 1,
                Comparator.comparingInt(
                        String::length
                ).reversed().thenComparing(
                        Comparator.naturalOrder()
                )
        );

        for (String entity : entities) {

            for (String marker : markers) {

                if (containsPhrase(
                        text, marker + " " + entity)) {

                    return entity;
                }
            }
        }

        return "";
    }

    static String extractFallbackEntity(
            String text, String markers) {

        Pattern pattern = Pattern.compile(
                "\\b(?:" + markers + ")\\s+(.+?)"
                + "(?=\\s+(?:in|at|near|for|with|paying"
                + "|offering|based|from)\\b|$)"
        );

        Matcher matcher = pattern.matcher(text);

        return matcher.find()
                ? matcher.group(1).trim() : "";
    }

    // ==========================================
    // NATURAL LANGUAGE QUERY PARSER
    // ==========================================

    static SearchQuery parseQuery(String input) {

        SearchQuery query = new SearchQuery();

        query.original = input;

        String text = input.toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ").trim();

        // Detect salary-based sorting.

        if (text.matches(
                ".*\\b(?:highest[- ]paying|best[- ]paying"
                + "|top[- ]paying|highest salary)\\b.*")) {

            query.highestPaying = true;
        }

        if (text.matches(
                ".*\\b(?:lowest[- ]paying"
                + "|lowest salary)\\b.*")) {

            query.lowestPaying = true;
        }

        text = text.replaceAll(
                "\\b(?:highest[- ]paying|best[- ]paying"
                + "|top[- ]paying|highest salary"
                + "|lowest[- ]paying|lowest salary)\\b",
                " "
        );

        // Detect followed-company search.

        if (text.matches(
                ".*\\b(?:companies i follow"
                + "|companies that i follow"
                + "|followed companies"
                + "|my followed companies)\\b.*")) {

            query.followedOnly = true;

            text = text.replaceAll(
                    "\\b(?:my followed companies"
                    + "|companies that i follow"
                    + "|companies i follow"
                    + "|followed companies)\\b",
                    " "
            );
        }

        // Extract salary before removing punctuation.

        if (text.matches(
                ".*\\b(?:usd|eur|gbp)\\b.*")
                || text.contains("us$")) {

            query.warnings.add(
                    "Only CAD salary searches are supported."
            );
        }

        text = extractSalary(text, query);

        // Detect employment type.

        text = normalize(text);

        Map<String, String> employmentTypes =
                new LinkedHashMap<>();

        employmentTypes.put("full time", "Full-time");
        employmentTypes.put("part time", "Part-time");
        employmentTypes.put("internships", "Internship");
        employmentTypes.put("internship", "Internship");
        employmentTypes.put("intern", "Internship");
        employmentTypes.put("co op", "Co-op");
        employmentTypes.put("coop", "Co-op");
        employmentTypes.put("contract", "Contract");
        employmentTypes.put("temporary", "Temporary");
        employmentTypes.put("permanent", "Permanent");

        Set<String> detectedTypes = new LinkedHashSet<>();

        for (var entry : employmentTypes.entrySet()) {

            if (containsPhrase(text, entry.getKey())) {

                detectedTypes.add(entry.getValue());

                text = removePhrase(
                        text, entry.getKey()
                );
            }
        }

        if (detectedTypes.size() == 1) {

            query.type = detectedTypes.iterator().next();

        } else if (detectedTypes.size() > 1) {

            query.warnings.add(
                    "Specify only one employment type per search."
            );
        }

        // Detect work arrangement.

        Map<String, String> workModes =
                new LinkedHashMap<>();

        workModes.put("work from home", "Remote");
        workModes.put("work remotely", "Remote");
        workModes.put("remote", "Remote");
        workModes.put("hybrid", "Hybrid");
        workModes.put("on site", "On-site");
        workModes.put("onsite", "On-site");
        workModes.put("in person", "On-site");

        Set<String> detectedModes = new LinkedHashSet<>();

        for (var entry : workModes.entrySet()) {

            if (containsPhrase(text, entry.getKey())) {

                detectedModes.add(entry.getValue());

                text = removePhrase(
                        text, entry.getKey()
                );
            }
        }

        if (detectedModes.size() == 1) {

            query.mode = detectedModes.iterator().next();

        } else if (detectedModes.size() > 1) {

            query.warnings.add(
                    "Specify only one work mode per search."
            );
        }

        // Remove remaining salary expressions.

        text = text.replaceAll(
                "\\b(?:per year|a year|annually|annual"
                + "|yearly|per hour|an hour|hourly"
                + "|per month|monthly|per week|weekly"
                + "|per day|daily|cad|dollars"
                + "|paying|salary|earning|offering)\\b",
                " "
        );

        text = text.replaceAll("\\s+", " ").trim();

        // Detect location using dataset vocabulary.

        query.location = extractKnownEntity(
                text, knownLocations, "in", "near", "based in"
        );

        if (query.location.isBlank()) {

            query.location = extractFallbackEntity(
                    text, "in|near"
            );
        }

        if (!query.location.isBlank()) {

            text = removePhrase(
                    text, "based in " + query.location
            );

            text = removePhrase(
                    text, "in " + query.location
            );

            text = removePhrase(
                    text, "near " + query.location
            );
        }

        // Detect company name.

        query.company = extractKnownEntity(
                text, knownCompanies, "at", "with", "for"
        );

        if (query.company.isBlank()) {

            query.company = extractFallbackEntity(
                    text, "at"
            );
        }

        if (!query.company.isBlank()) {

            text = removePhrase(
                    text, "at " + query.company
            );

            text = removePhrase(
                    text, "with " + query.company
            );

            text = removePhrase(
                    text, "for " + query.company
            );
        }

        // Remove conversational words.

        text = text.replaceAll(
                "\\b(?:find|show|search|looking|look"
                + "|want|need|give|display|list|get"
                + "|me|my|i|am|would|like|please"
                + "|can|you|some|any|all|the|a|an"
                + "|jobs|job|positions|position"
                + "|opportunities|opportunity"
                + "|roles|role|available"
                + "|companies|company|hiring"
                + "|work|working|with|for|at|in"
                + "|from|as|that|are|is|and)\\b",
                " "
        );

        query.title = canonicalTitle(text);

        if (query.minimumSalary > query.maximumSalary) {

            query.warnings.add(
                    "Minimum salary exceeds maximum salary."
            );
        }

        if (query.highestPaying && query.lowestPaying) {

            query.warnings.add(
                    "Conflicting salary sorting instructions."
            );
        }

        return query;
    }

    // ==========================================
    // DISPLAY EXTRACTED SEARCH CRITERIA
    // ==========================================

    static String any(String value) {

        return value.isBlank() ? "Any" : value;
    }

    static String salaryText(SearchQuery query) {

        if (query.minimumSalary == 0
                && Double.isInfinite(query.maximumSalary)) {

            return "Any";
        }

        if (Double.isInfinite(query.maximumSalary)) {

            return money(query.minimumSalary)
                    + " or more";
        }

        if (query.minimumSalary == 0) {

            return "Up to "
                    + money(query.maximumSalary);
        }

        return money(query.minimumSalary)
                + " - "
                + money(query.maximumSalary);
    }

    static void displayQuery(SearchQuery query) {

        System.out.println(
                "\n===== NATURAL LANGUAGE INTERPRETATION ====="
        );

        System.out.println(
                "Original query: " + query.original
        );

        System.out.println(
                "Detected job title: " + any(query.title)
        );

        System.out.println(
                "Detected location: " + any(query.location)
        );

        System.out.println(
                "Detected company: " + any(query.company)
        );

        System.out.println(
                "Employment type: " + any(query.type)
        );

        System.out.println(
                "Work arrangement: " + any(query.mode)
        );

        System.out.println(
                "Annual salary (CAD): " + salaryText(query)
        );

        System.out.println(
                "Followed companies only: "
                + (query.followedOnly ? "Yes" : "No")
        );

        System.out.println(
                "Sorting: "
                + (query.highestPaying
                   ? "Highest salary"
                   : query.lowestPaying
                     ? "Lowest salary"
                     : "Relevance")
        );

        for (String warning : query.warnings) {

            System.out.println("Warning: " + warning);
        }
    }

    // ==========================================
    // LOCATION MATCHING
    // ==========================================

    static boolean matchesLocation(
            String actual, String requested) {

        if (requested.isBlank()) return true;

        if (containsPhrase(actual, requested)) {

            return true;
        }

        String abbreviation =
                provinces.get(normalize(requested));

        if (abbreviation != null
                && containsPhrase(actual, abbreviation)) {

            return true;
        }

        for (var entry : provinces.entrySet()) {

            if (requested.equals(entry.getValue())
                    && containsPhrase(
                            actual, entry.getKey())) {

                return true;
            }
        }

        // Canadian province indicates a Canadian location.

        if (requested.equals("canada")) {

            for (var entry : provinces.entrySet()) {

                if (containsPhrase(actual, entry.getKey())
                        || containsPhrase(
                                actual, entry.getValue())) {

                    return true;
                }
            }
        }

        return false;
    }

    // ==========================================
    // WORK MODE MATCHING
    // ==========================================

    static boolean matchesMode(
            String actual, String requested) {

        if (requested.isBlank()) return true;

        String value = normalize(actual);

        return switch (requested) {

            case "Remote" ->
                    !containsPhrase(value, "hybrid")
                    && (containsPhrase(value, "remote")
                    || containsPhrase(value, "telework")
                    || containsPhrase(
                            value, "work from home"));

            case "Hybrid" ->
                    containsPhrase(value, "hybrid");

            case "On-site" ->
                    !containsPhrase(value, "hybrid")
                    && (containsPhrase(value, "on site")
                    || containsPhrase(value, "onsite")
                    || containsPhrase(value, "in person"));

            default -> containsPhrase(value, requested);
        };
    }

    // ==========================================
    // EMPLOYMENT TYPE MATCHING
    // ==========================================

    static boolean matchesType(
            Job job, String requested) {

        if (requested.isBlank()) return true;

        String actual = normalize(job.type());

        if (containsPhrase(actual, requested)) {

            return true;
        }

        // Internships and co-op may appear in job titles.

        if (requested.equals("Internship")) {

            return containsPhrase(actual, "intern")
                    || containsPhrase(job.title(), "intern")
                    || containsPhrase(
                            job.title(), "internship");
        }

        if (requested.equals("Co-op")) {

            return containsPhrase(actual, "coop")
                    || containsPhrase(job.title(), "co op")
                    || containsPhrase(job.title(), "coop");
        }

        return false;
    }

    // ==========================================
    // SALARY FILTERING
    // ==========================================

    static boolean matchesSalary(
            Job job, SearchQuery query) {

        if (query.minimumSalary == 0
                && Double.isInfinite(query.maximumSalary)) {

            return true;
        }

        double[] salary = annualSalary(job.salary());

        // Unknown salary cannot satisfy a salary filter.

        if (salary == null) return false;

        // Require the advertised range to fit the criteria.

        return salary[0] >= query.minimumSalary
                && salary[1] <= query.maximumSalary;
    }

    static double salaryMidpoint(Job job) {

        double[] salary = annualSalary(job.salary());

        return salary == null
                ? -1
                : (salary[0] + salary[1]) / 2;
    }

    // ==========================================
    // JACCARD SIMILARITY
    // ==========================================

    static double jaccardSimilarity(
            String first, String second) {

        Set<String> a = tokenize(
                canonicalTitle(first)
        );

        Set<String> b = tokenize(
                canonicalTitle(second)
        );

        if (a.isEmpty() || b.isEmpty()) return 0;

        Set<String> intersection = new HashSet<>(a);
        intersection.retainAll(b);

        Set<String> union = new HashSet<>(a);
        union.addAll(b);

        return (double) intersection.size()
                / union.size();
    }

    // ==========================================
    // QUERY KEYWORD COVERAGE
    // ==========================================

    static double keywordCoverage(
            String title, String requested) {

        Set<String> actual =
                tokenize(canonicalTitle(title));

        Set<String> expected =
                tokenize(canonicalTitle(requested));

        if (expected.isEmpty()) return 1;

        Set<String> common = new HashSet<>(actual);

        common.retainAll(expected);

        return (double) common.size()
                / expected.size();
    }

    // ==========================================
    // RETRIEVE CANDIDATES USING INVERTED INDEX
    // ==========================================

    static Set<Integer> retrieveCandidates(
            SearchQuery query) {

        Set<Integer> candidates = new HashSet<>();

        if (query.title.isBlank()) {

            candidates.addAll(jobMap.keySet());

            return candidates;
        }

        for (String word : tokenize(query.title)) {

            candidates.addAll(
                    invertedIndex.getOrDefault(
                            word, Set.of()
                    )
            );
        }

        return candidates;
    }

    // ==========================================
    // INTELLIGENT SEARCH AND WEIGHTED RANKING
    // ==========================================

    static List<SearchResult> search(
            SearchQuery query) {

        List<SearchResult> results =
                new ArrayList<>();

        if (!query.warnings.isEmpty()) {

            return results;
        }

        Set<Integer> candidates =
                retrieveCandidates(query);

        System.out.println(
                "\nCandidate jobs retrieved: "
                + candidates.size()
        );

        for (int id : candidates) {

            Job job = jobMap.get(id);

            if (job == null) continue;

            // Apply explicit search criteria.

            if (!matchesLocation(
                    job.location(), query.location)) {

                continue;
            }

            if (!query.company.isBlank()
                    && !containsPhrase(
                            job.company(), query.company)) {

                continue;
            }

            if (!matchesType(job, query.type)) {

                continue;
            }

            if (!matchesMode(job.mode(), query.mode)) {

                continue;
            }

            if (!matchesSalary(job, query)) {

                continue;
            }

            if (query.followedOnly
                    && !followedCompanies.contains(
                            normalize(job.company()))) {

                continue;
            }

            // Exclude unknown salaries from salary ranking.

            if ((query.highestPaying || query.lowestPaying)
                    && salaryMidpoint(job) < 0) {

                continue;
            }

            double score = 0;
            int totalWeight = 0;

            List<String> reasons = new ArrayList<>();

            // Job title relevance: 50 points.

            if (!query.title.isBlank()) {

                totalWeight += 50;

                double coverage = keywordCoverage(
                        job.title(), query.title
                );

                double similarity = jaccardSimilarity(
                        job.title(), query.title
                );

                // Reject weak or incomplete title matches.

                if (coverage < 0.60) continue;

                boolean exactPhrase = containsPhrase(
                        canonicalTitle(job.title()),
                        query.title
                );

                double titleScore = exactPhrase
                        ? 1
                        : 0.70 * coverage
                          + 0.30 * similarity;

                score += 50 * titleScore;

                reasons.add(
                        exactPhrase
                                ? "Matching job title phrase"
                                : "Related job title keywords"
                );
            }

            // Location: 15 points.

            if (!query.location.isBlank()) {

                totalWeight += 15;
                score += 15;

                reasons.add("Matches requested location");
            }

            // Company: 10 points.

            if (!query.company.isBlank()) {

                totalWeight += 10;
                score += 10;

                reasons.add("Matches requested company");
            }

            // Employment type: 10 points.

            if (!query.type.isBlank()) {

                totalWeight += 10;
                score += 10;

                reasons.add("Matches employment type");
            }

            // Work mode: 10 points.

            if (!query.mode.isBlank()) {

                totalWeight += 10;
                score += 10;

                reasons.add("Matches work arrangement");
            }

            // Salary: 5 points.

            if (query.minimumSalary > 0
                    || !Double.isInfinite(
                            query.maximumSalary)) {

                totalWeight += 5;
                score += 5;

                reasons.add("Meets salary criteria");
            }

            // Integration with Company Following.

            if (query.followedOnly) {

                totalWeight += 10;
                score += 10;

                reasons.add("Company you follow");
            }

            int finalScore = totalWeight == 0
                    ? 100
                    : (int) Math.round(
                            score * 100 / totalWeight
                    );

            results.add(new SearchResult(
                    job, finalScore, reasons
            ));
        }

        // ======================================
        // SORT RESULTS USING QUICK SORT
        // ======================================

        Comparator<SearchResult> comparator =
                Comparator.comparingInt(
                        SearchResult::score
                ).reversed().thenComparingInt(
                        r -> r.job().id()
                );

        if (query.highestPaying) {

            comparator = Comparator
                    .comparingDouble(
                            (SearchResult r) ->
                                    salaryMidpoint(r.job())
                    )
                    .reversed()
                    .thenComparing(comparator);

        } else if (query.lowestPaying) {

            comparator = Comparator
                    .comparingDouble(
                            (SearchResult r) ->
                                    salaryMidpoint(r.job())
                    )
                    .thenComparing(comparator);
        }

        quickSort(
                results,
                0,
                results.size() - 1,
                comparator
        );

        return results;
    }

    // ==========================================
    // CONSOLE SEARCH RESULTS
    // ==========================================

    static void displayResults(
            List<SearchResult> results, int limit) {

        System.out.println(
                "\n===== INTELLIGENT SEARCH RESULTS ====="
        );

        System.out.println(
                "Total matching jobs: " + results.size()
        );

        if (results.isEmpty()) {

            System.out.println(
                    "No jobs satisfy the search criteria."
            );

            System.out.println(
                    "Try a broader title, location or salary range."
            );

            return;
        }

        for (int i = 0;
                i < Math.min(limit, results.size()); i++) {

            SearchResult result = results.get(i);

            Job job = result.job();

            System.out.println(
                    "\nRank " + (i + 1)
                    + " | Job ID: " + job.id()
            );

            System.out.println(
                    "Job title: " + job.title()
            );

            System.out.println(
                    "Company: " + job.company()
            );

            System.out.println(
                    "Location: " + job.location()
            );

            System.out.println(
                    "Salary: " + job.salary()
            );

            System.out.println(
                    "Employment type: " + job.type()
            );

            System.out.println(
                    "Work arrangement: " + job.mode()
            );

            System.out.println(
                    "Relevance score: "
                    + result.score() + "%"
            );

            if (followedCompanies.contains(
                    normalize(job.company()))) {

                System.out.println(
                        "Company status: Following"
                );
            }

            System.out.println(
                    "Matched criteria: "
                    + String.join(", ", result.reasons())
            );

            System.out.println(
                    "Job link: " + job.link()
            );

            System.out.println(
                    "------------------------------------------"
            );
        }

        System.out.println(
                "\nDisplaying "
                + Math.min(limit, results.size())
                + " of " + results.size() + " results."
        );
    }

    // ==========================================
    // HTML SEARCH CRITERIA
    // ==========================================

    static void appendCriterion(
            StringBuilder html,
            String label,
            String value) {

        html.append("<div class='criterion'>")
                .append("<span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(escape(value))
                .append("</strong></div>");
    }

    // ==========================================
    // GENERATE HTML SEARCH RESULTS
    // ==========================================

    static void generateHTML(
            SearchQuery query,
            List<SearchResult> results)
            throws IOException {

        StringBuilder html = htmlHeader(
                "Intelligent Job Search | Job Hunt",
                "Intelligent Job Search"
        );

        html.append("""
                <style>

                .search-hero {
                    background: linear-gradient(
                        120deg, #0f172a, #1e3a8a
                    );
                    color: white;
                    padding: 35px;
                    border-radius: 14px;
                    margin-bottom: 20px;
                }

                .search-hero h1 {
                    font-size: 32px;
                    margin-bottom: 10px;
                }

                .query-box {
                    background: white;
                    color: #191919;
                    padding: 20px;
                    border-radius: 10px;
                    margin-top: 20px;
                    font-size: 18px;
                    line-height: 1.6;
                }

                .criteria-grid {
                    display: grid;
                    grid-template-columns:
                        repeat(auto-fit, minmax(190px, 1fr));
                    gap: 15px;
                }

                .criterion {
                    background: #f8fafc;
                    border: 1px solid #e2e8f0;
                    padding: 16px;
                    border-radius: 10px;
                }

                .criterion span {
                    display: block;
                    color: #64748b;
                    font-size: 13px;
                    margin-bottom: 8px;
                }

                .criterion strong {
                    font-size: 16px;
                    color: #0f172a;
                    overflow-wrap: anywhere;
                }

                .rank {
                    color: #64748b;
                    font-size: 13px;
                    font-weight: bold;
                    margin-bottom: 10px;
                }

                .salary-text {
                    color: #166534;
                    font-weight: bold;
                    font-size: 17px;
                }

                .warning {
                    background: #fff7ed;
                    border: 1px solid #fed7aa;
                    padding: 15px;
                    border-radius: 8px;
                    color: #9a3412;
                }

                </style>
                """);

        // Search query header

        html.append("""
                <section class="search-hero">

                <h1>Intelligent Job Search</h1>

                <p>
                    Discover career opportunities using
                    natural language.
                </p>

                <div class="query-box">
                """);

        html.append(escape(query.original))
                .append("</div></section>");

        // Automatically extracted search criteria

        html.append("<section class='card'>")
                .append("<h2>Search Interpretation</h2>")
                .append("<p class='muted'>")
                .append("Automatically extracted criteria ")
                .append("from your natural language query.</p>")
                .append("<div class='criteria-grid'>");

        appendCriterion(
                html, "Job Title", any(query.title)
        );

        appendCriterion(
                html, "Location", any(query.location)
        );

        appendCriterion(
                html, "Company", any(query.company)
        );

        appendCriterion(
                html, "Employment Type", any(query.type)
        );

        appendCriterion(
                html, "Work Arrangement", any(query.mode)
        );

        appendCriterion(
                html, "Annual Salary (CAD)",
                salaryText(query)
        );

        appendCriterion(
                html, "Followed Companies Only",
                query.followedOnly ? "Yes" : "No"
        );

        appendCriterion(
                html, "Sorting",
                query.highestPaying
                        ? "Highest Salary"
                        : query.lowestPaying
                          ? "Lowest Salary"
                          : "Relevance"
        );

        html.append("</div>");

        for (String warning : query.warnings) {

            html.append("<p class='warning'>")
                    .append(escape(warning))
                    .append("</p>");
        }

        html.append("</section>");

        // Search statistics

        Set<String> companies = new HashSet<>();

        Set<String> locations = new HashSet<>();

        int followedMatches = 0;

        for (SearchResult result : results) {

            Job job = result.job();

            if (!missing(job.company())) {

                companies.add(normalize(job.company()));
            }

            if (!missing(job.location())) {

                locations.add(normalize(job.location()));
            }

            if (followedCompanies.contains(
                    normalize(job.company()))) {

                followedMatches++;
            }
        }

        html.append("<section class='card'>")
                .append("<h2>Search Overview</h2>")
                .append("<div class='metrics'>");

        appendMetric(
                html, "Matching Jobs",
                String.valueOf(results.size())
        );

        appendMetric(
                html, "Companies",
                String.valueOf(companies.size())
        );

        appendMetric(
                html, "Locations",
                String.valueOf(locations.size())
        );

        appendMetric(
                html, "Jobs from Followed Companies",
                String.valueOf(followedMatches)
        );

        html.append("</div></section>");

        // Ranked job results

        html.append("<section class='card'>")
                .append("<h2>Search Results</h2>");

        if (results.isEmpty()) {

            html.append("""
                    <p>No matching jobs found.</p>

                    <p class="muted">
                        Try adjusting your search criteria.
                    </p>
                    """);
        }

        for (int i = 0; i < results.size(); i++) {

            SearchResult result = results.get(i);

            Job job = result.job();

            html.append("<div class='job-card'>");

            html.append("<div class='rank'>Rank ")
                    .append(i + 1)
                    .append(" | Job ID: ")
                    .append(job.id())
                    .append("</div>");

            html.append("<div class='job-header'>")
                    .append("<div><h3>")
                    .append(escape(job.title()))
                    .append("</h3><p>")
                    .append(escape(job.company()))
                    .append("</p><p class='muted'>")
                    .append(displayValue(job.location()))
                    .append("</p></div>");

            html.append("<span class='match'>")
                    .append(result.score())
                    .append("% relevance</span></div>");

            // Relevance progress bar

            html.append(
                    "<div class='bar' style='margin:15px 0'>"
            );

            html.append("<div class='bar-fill' style='")
                    .append("background:#16803d;width:")
                    .append(result.score())
                    .append("%'></div></div>");

            // Job information

            html.append("<p class='salary-text'>")
                    .append(displayValue(job.salary()))
                    .append("</p>");

            if (!missing(job.type())) {

                html.append("<span class='tag'>")
                        .append(escape(job.type()))
                        .append("</span>");
            }

            if (!missing(job.mode())) {

                html.append("<span class='tag'>")
                        .append(escape(job.mode()))
                        .append("</span>");
            }

            if (followedCompanies.contains(
                    normalize(job.company()))) {

                html.append("<span class='tag'>")
                        .append("&#10003; Following Company")
                        .append("</span>");
            }

            html.append("<p><strong>Posted:</strong> ")
                    .append(displayValue(job.posted()))
                    .append("</p>");

            html.append("<p class='muted'>Source: ")
                    .append(displayValue(job.source()))
                    .append("</p>");

            if (!result.reasons().isEmpty()) {

                html.append(
                        "<p><strong>Why this job matches:</strong></p>"
                );

                for (String reason : result.reasons()) {

                    html.append("<p class='muted'>")
                            .append("&#10003; ")
                            .append(escape(reason))
                            .append("</p>");
                }
            }

            String link = safeLink(job.link());

            if (!link.isBlank()) {

                html.append("<a class='button' href='")
                        .append(escape(link))
                        .append("' target='_blank'")
                        .append(" rel='noopener noreferrer'>")
                        .append("View Job</a>");
            }

            html.append("</div>");
        }

        html.append("</section>");

        htmlFooter(html, "Intelligent Natural Language Search");

        writeHTML(
                HTML_FILE, html.toString(), true
        );
    }

    // ==========================================
    // EXAMPLE NATURAL LANGUAGE QUERIES
    // ==========================================

    static void displayExamples() {

        System.out.println("""

                ===== EXAMPLE SEARCH QUERIES =====

                1. Find software developer jobs in Ontario

                2. Show remote software developer jobs

                3. Find cybersecurity internships in Toronto

                4. Show hybrid data analyst jobs

                5. Find full-time software engineer jobs at Amazon

                6. Find software developer jobs paying at least $90000

                7. Show data analyst jobs paying between $70000 and $100000

                8. Find the highest-paying developer jobs in Canada

                9. Show jobs at companies I follow

                10. Find remote jobs at companies I follow

                11. Find software developer jobs paying above $40 per hour

                12. Show the highest-paying jobs at companies I follow

                """);
    }

    // ==========================================
    // PERFORM NATURAL LANGUAGE SEARCH
    // ==========================================

    static void performSearch(Scanner sc)
            throws IOException {

        System.out.println(
                "\n===== INTELLIGENT JOB SEARCH ====="
        );

        String input = ask(
                sc,
                "Describe the job you are looking for:\n> "
        );

        if (input.isBlank()) {

            System.out.println(
                    "Please enter a search query."
            );

            return;
        }

        loadFollowedCompanies();

        SearchQuery query;

        try {

            query = parseQuery(input);

        } catch (NumberFormatException e) {

            System.out.println(
                    "Unable to interpret salary amount."
            );

            return;
        }

        displayQuery(query);

        if (!query.warnings.isEmpty()) {

            System.out.println(
                    "Please correct the query and search again."
            );

            return;
        }

        String confirm = ask(
                sc,
                "\nSearch using these criteria? (Y/N): "
        );

        if (!confirm.equalsIgnoreCase("y")
                && !confirm.equalsIgnoreCase("yes")) {

            System.out.println("Search cancelled.");

            return;
        }

        lastQuery = query;

        lastResults = search(query);

        displayResults(lastResults, 10);

        String generate = ask(
                sc,
                "\nGenerate HTML search results? (Y/N): "
        );

        if (generate.equalsIgnoreCase("y")
                || generate.equalsIgnoreCase("yes")) {

            generateHTML(lastQuery, lastResults);
        }
    }

    // ==========================================
    // MAIN METHOD
    // ==========================================

    public static void main(String[] args) {

        System.out.println("""
                ==========================================
                  JOB HUNT - INTELLIGENT JOB SEARCH
                ==========================================
                """);

        try {

            loadJobs();

            buildInvertedIndex();

            loadFollowedCompanies();

            System.out.println(
                    "Followed companies loaded: "
                    + followedCompanies.size()
            );

            try (Scanner sc = new Scanner(System.in)) {

                while (true) {

                    System.out.println("""

                            ===== MAIN MENU =====

                            1. Intelligent Natural Language Search
                            2. View Example Search Queries
                            3. Display All Last Search Results
                            4. Generate HTML Search Results
                            0. Exit

                            """);

                    try {

                        switch (ask(sc, "Choose option: ")) {

                            case "1" -> performSearch(sc);

                            case "2" -> displayExamples();

                            case "3" -> {

                                if (lastQuery == null) {

                                    System.out.println(
                                            "Perform a search first."
                                    );

                                } else {

                                    displayResults(
                                            lastResults,
                                            lastResults.size()
                                    );
                                }
                            }

                            case "4" -> {

                                if (lastQuery == null) {

                                    System.out.println(
                                            "Perform a search first."
                                    );

                                } else {

                                    generateHTML(
                                            lastQuery, lastResults
                                    );
                                }
                            }

                            case "0" -> {

                                System.out.println(
                                        "Thank you for using Job Hunt."
                                );

                                return;
                            }

                            default -> System.out.println(
                                    "Invalid option."
                            );
                        }

                    } catch (IOException e) {

                        System.out.println(
                                "Operation failed: "
                                + e.getMessage()
                        );
                    }
                }
            }

        } catch (IOException e) {

            System.out.println(
                    "Error: " + e.getMessage()
            );

            System.out.println(
                    "Make sure combined_jobs.csv "
                    + "exists inside your project root."
            );
        }
    }
}