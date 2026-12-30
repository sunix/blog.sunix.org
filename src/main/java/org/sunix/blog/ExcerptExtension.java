package org.sunix.blog;

import io.quarkus.qute.TemplateExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.node.Node;

/**
 * Qute Template Extension to extract excerpt from blog posts.
 * This extension adds an excerpt() method to blog post objects
 * that extracts and formats content before the <!-- more --> marker.
 */
@TemplateExtension
public class ExcerptExtension {

    private static final Pattern MORE_MARKER = Pattern.compile("<!--\\s*more\\s*-->", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final int MAX_EXCERPT_LENGTH = 500;
    private static final int MAX_META_DESCRIPTION_LENGTH = 200;
    private static final int MIN_MATCHING_WORDS = 2;  // Reduced from 3 to 2 to handle cases like "why-we-estimate"
    
    // Common stop words to exclude from matching
    private static final java.util.Set<String> STOP_WORDS = java.util.Set.of(
        "the", "and", "with", "for", "from", "are", "was", "were", "been",
        "have", "has", "had", "but", "not", "you", "all", "can", "her",
        "him", "his", "how", "its", "our", "out", "she", "who", "boy",
        "did", "get", "may", "now", "old", "run", "too", "any", "day",
        "guy", "kid", "let", "say", "use"
    );
    
    // Word similarity mappings for semantic matching
    private static final java.util.Map<String, String> WORD_STEMS = java.util.Map.of(
        "gmail", "email",
        "email", "gmail"
    );

    /**
     * Extracts the excerpt from a blog post.
     * 
     * @param post The post object (will have url property)
     * @return The excerpt text, or empty string if no excerpt is found
     */
    public static String excerpt(Object post) {
        try {
            // Prefer the exact source file, and fall back to matching the URL
            Path sourcePath = getSourceFile(post);
            if (sourcePath == null) {
                String url = getUrl(post);
                if (url == null || url.isEmpty()) {
                    return "";
                }
                sourcePath = urlToFilePath(url);
            }
            if (sourcePath == null || !Files.exists(sourcePath)) {
                return "";
            }

            // Read the markdown content
            String content = Files.readString(sourcePath);
            
            // Extract content before <!-- more --> marker
            String excerptMarkdown = extractBeforeMoreMarker(content);
            if (excerptMarkdown.isEmpty()) {
                return "";
            }

            // Convert markdown to HTML
            String html = markdownToHtml(excerptMarkdown);
            
            // Strip HTML tags to get plain text
            String plainText = stripHtmlTags(html);
            
            // Trim and truncate if needed
            return truncate(plainText.trim(), MAX_EXCERPT_LENGTH);
        } catch (Exception e) {
            // Silently fail and return empty string
            return "";
        }
    }

    /**
     * Returns the text used in link previews and search results:
     * the page's own description, else its excerpt, else the fallback.
     */
    public static String metaDescription(Object page, String fallback) {
        String text = callStringMethod(page, "description");
        if (text.isBlank()) {
            text = excerpt(page);
        }
        if (text.isBlank()) {
            text = fallback != null ? fallback : "";
        }
        return truncate(text.trim(), MAX_META_DESCRIPTION_LENGTH);
    }

    /**
     * Shortens the text to the given length without cutting words.
     */
    private static String truncate(String text, int maxLength) {
        if (text.length() <= maxLength) {
            return text;
        }
        String shortened = text.substring(0, maxLength);
        int lastSpace = shortened.lastIndexOf(' ');
        if (lastSpace > 0) {
            shortened = shortened.substring(0, lastSpace);
        }
        return shortened + "...";
    }

    /**
     * Finds the source file from the page's source path, or null if unavailable.
     */
    private static Path getSourceFile(Object post) {
        String path = callStringMethod(post, "sourcePath");
        if (path.isEmpty()) {
            return null;
        }
        for (Path candidate : new Path[] { Paths.get("content", path), Paths.get(path) }) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Calls a no-argument method using reflection, returning "" if it is missing or returns null.
     */
    private static String callStringMethod(Object target, String name) {
        try {
            Object result = target.getClass().getMethod(name).invoke(target);
            return result != null ? result.toString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Gets the URL from a post object using reflection.
     */
    private static String getUrl(Object post) {
        try {
            java.lang.reflect.Method method = post.getClass().getMethod("url");
            Object result = method.invoke(post);
            return result != null ? result.toString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Converts a post URL to the file path.
     */
    private static Path urlToFilePath(String url) {
        try {
            // Remove leading and trailing slashes
            url = url.replaceAll("^/+|/+$", "");
            final String finalUrl = url; // Make final for use in lambda
            
            // Try to find the file in content/posts
            Path contentDir = Paths.get("content/posts");
            if (!Files.exists(contentDir)) {
                return null;
            }

            // URL format is typically: posts/long-slug-name
            // Directory format is: YYYY-MM-DD-shorter-slug.md
            String[] parts = finalUrl.split("/");
            if (parts.length < 2) {
                return null;
            }
            
            // Get the slug (last part of URL)
            String slug = parts[parts.length - 1];
            
            // Find matching directory - use fuzzy matching
            // Extract key words from slug (remove common words)
            String[] slugWords = slug.toLowerCase()
                .replaceAll("[^a-z0-9-]", "")
                .split("-");
            
            try (var stream = Files.list(contentDir)) {
                var matchingPath = stream
                    .filter(p -> {
                        String dirName = p.getFileName().toString().toLowerCase();
                        if (!Files.isDirectory(p) || !dirName.endsWith(".md")) {
                            return false;
                        }
                        
                        // Remove date prefix and .md suffix
                        dirName = dirName.replaceAll("^\\d{4}-\\d{2}-\\d{2}-", "").replace(".md", "");
                        
                        // Count matching words (must have at least MIN_MATCHING_WORDS)
                        int matchCount = 0;
                        for (String word : slugWords) {
                            // Skip short or stop words
                            if (word.length() <= 2 || STOP_WORDS.contains(word)) {
                                continue;
                            }
                            
                            // Check if word (or its stem) is in directory name
                            String wordToMatch = WORD_STEMS.getOrDefault(word, word);
                            if (dirName.contains(word) || (wordToMatch != word && dirName.contains(wordToMatch))) {
                                matchCount++;
                            } else if (word.length() >= 4) {
                                // Check if any word in the directory starts with this slug word or vice versa
                                String[] dirWords = dirName.split("-");
                                for (String dirWord : dirWords) {
                                    if (dirWord.length() >= 4) {
                                        // Check word stem matching
                                        String dirWordStem = WORD_STEMS.getOrDefault(dirWord, dirWord);
                                        if (word.equals(dirWordStem) || dirWord.equals(wordToMatch)) {
                                            matchCount++;
                                            break;
                                        }
                                        // Check prefix matching
                                        if (dirWord.startsWith(word) || word.startsWith(dirWord)) {
                                            matchCount++;
                                            break;
                                        }
                                        // Check common prefix (e.g., "migrating" and "migration" share "migrat")
                                        int commonPrefixLen = getCommonPrefixLength(word, dirWord);
                                        if (commonPrefixLen >= 5) {
                                            matchCount++;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                        
                        return matchCount >= Math.min(MIN_MATCHING_WORDS, slugWords.length / 2);
                    })
                    .findFirst();
                
                if (matchingPath.isPresent()) {
                    Path indexMd = matchingPath.get().resolve("index.md");
                    if (Files.exists(indexMd)) {
                        return indexMd;
                    }
                }
            }
            
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Gets the length of the common prefix between two strings.
     */
    private static int getCommonPrefixLength(String s1, String s2) {
        int minLen = Math.min(s1.length(), s2.length());
        int i = 0;
        while (i < minLen && s1.charAt(i) == s2.charAt(i)) {
            i++;
        }
        return i;
    }

    /**
     * Extracts content before the <!-- more --> marker.
     */
    private static String extractBeforeMoreMarker(String content) {
        // Remove YAML frontmatter first
        content = removeFrontmatter(content);
        
        Matcher matcher = MORE_MARKER.matcher(content);
        if (matcher.find()) {
            return content.substring(0, matcher.start()).trim();
        }
        return "";
    }

    /**
     * Removes YAML frontmatter from the content.
     */
    private static String removeFrontmatter(String content) {
        if (content.startsWith("---")) {
            int endOfFrontmatter = content.indexOf("---", 3);
            if (endOfFrontmatter > 0) {
                return content.substring(endOfFrontmatter + 3).trim();
            }
        }
        return content;
    }

    /**
     * Converts markdown to HTML using CommonMark.
     */
    private static String markdownToHtml(String markdown) {
        Parser parser = Parser.builder().build();
        HtmlRenderer renderer = HtmlRenderer.builder().build();
        
        Node document = parser.parse(markdown);
        return renderer.render(document);
    }

    /**
     * Strips HTML tags from the text.
     */
    private static String stripHtmlTags(String html) {
        // Replace common HTML entities
        String text = html.replace("&nbsp;", " ")
                         .replace("&lt;", "<")
                         .replace("&gt;", ">")
                         .replace("&amp;", "&")
                         .replace("&quot;", "\"");
        
        // Remove HTML tags
        text = HTML_TAG_PATTERN.matcher(text).replaceAll("");
        
        // Normalize whitespace
        text = text.replaceAll("\\s+", " ");
        
        return text.trim();
    }
}
