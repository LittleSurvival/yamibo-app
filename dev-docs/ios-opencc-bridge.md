# Chinese text conversion on iOS

The reader setting selects a display conversion independently of the app language.
Default keeps the source text. Simplified and Traditional apply to the reader,
novel details and chapter labels. Stored posts and reading positions retain their
original values.

`IOSChineseConversionRepository` uses Core Foundation's
[CFStringTransform](https://developer.apple.com/documentation/corefoundation/cfstringtransform%28_%3A_%3A_%3A_%3A%29)
on a background dispatcher. The [ICU transforms](https://github.com/unicode-org/icu/blob/main/icu4c/source/data/translit/root.txt)
are `Hans-Hant` for Traditional and `Hant-Hans` for Simplified. The app uses the
system framework directly. Android continues to use `opencc4j`. Their vocabulary
and regional choices may differ.

For rich text, the UI sends text nodes together with a separator. Conversion
uses UTF-16 lengths so embedded separators and emoji survive the round trip.
URLs, attachment paths and formatting attributes are left alone. If conversion
fails or changes the number of text segments, the reader shows the original HTML.

## On-device verification

1. Open a novel with a simplified title, synopsis and formatted body.
2. Select Traditional in the reader. Check the current chapter, then go back and
   check the synopsis, title, resume button and catalog.
3. Resume reading at the same post. Check that links and inline images still open.
4. Switch to Simplified, then Default. Check the original text after reopening
   the novel and confirm that mixed Japanese text and emoji remain readable.
