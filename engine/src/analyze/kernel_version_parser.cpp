#include "kernel_version_parser.h"
#include <sstream>
#include <cstring>

#ifndef MIN
#define MIN(x, y)(x < y) ? (x) : (y)
#endif // !MIN

KernelVersionParser::KernelVersionParser(const std::vector<char>& file_buf) : m_file_buf(file_buf) {
  m_ver = find_kernel_versions();
  m_tag = find_kernel_tag();
}

KernelVersionParser::~KernelVersionParser() {}

std::string KernelVersionParser::get_kernel_version() const {
	return m_ver;
}

std::string KernelVersionParser::get_kernel_tag() const {
	return m_tag;
}

bool KernelVersionParser::is_kernel_version_less(const std::string& ver) const {
	if (!m_ver.empty()) {
		return is_version_less(m_ver, ver);
	}
	return false;
}

// Helper function to extract and print the version number starting from the given index
std::string KernelVersionParser::extract_version(const std::vector<char>& buffer, size_t start_index) const {
	std::string version;
	// Extract until we hit a non-version character or end of buffer
	while (start_index < buffer.size() && (isdigit(buffer[start_index]) || buffer[start_index] == '.')) {
		version.push_back(buffer[start_index]);
		++start_index;
	}
	return version;
}

// Function to search for Linux version patterns using memcmp
std::string KernelVersionParser::find_kernel_versions() const {
	const size_t safe_end = MIN(m_file_buf.size(), 256);
	const char* prefix = "Linux version ";
	const size_t prefix_len = strlen(prefix);

	for (size_t i = 0; i + prefix_len <= m_file_buf.size() - safe_end; ++i) {
		if (memcmp(m_file_buf.data() + i, prefix, prefix_len) == 0 && isdigit(m_file_buf[i + prefix_len])) {
			return extract_version(m_file_buf, i + prefix_len);
		}
	}
	return {};
}

// Function to extract the kernel tag (the full "Linux version ..." text ending at '\0').
// Returns the longest tag found across the buffer, or empty if none is found.
std::string KernelVersionParser::find_kernel_tag() const {
	const char* prefix = "Linux version ";
	const size_t prefix_len = strlen(prefix);
	std::string longest;

	for (size_t i = 0; i + prefix_len <= m_file_buf.size(); ++i) {
		if (memcmp(m_file_buf.data() + i, prefix, prefix_len) == 0 && isdigit(m_file_buf[i + prefix_len])) {
			// Find the end of the tag: continue forward until a '\0' terminator.
			size_t end = i;
			while (end < m_file_buf.size() && m_file_buf[end] != '\0') {
				++end;
			}
			const size_t len = end - i;
			if (len > longest.size()) {
				longest.assign(m_file_buf.data() + i, len);
			}
		}
	}
	return longest;
}


// Helper function to split the version string and convert to integers
std::vector<int> KernelVersionParser::parse_version(const std::string& version) const {
	std::vector<int> parts;
	if (version.empty() || version.size() > 64) return {};
	size_t start = 0;
	while (start <= version.size()) {
		size_t dot = version.find('.', start);
		size_t end = dot == std::string::npos ? version.size() : dot;
		if (end == start || parts.size() >= 8) return {};
		long long value = 0;
		for (size_t i = start; i < end; ++i) {
			char c = version[i];
			if (c < '0' || c > '9') return {};
			value = value * 10 + (c - '0');
			if (value > 2147483647LL) return {};
		}
		parts.push_back(static_cast<int>(value));
		if (dot == std::string::npos) break;
		start = dot + 1;
	}
	// Ensure we always have at least three parts (fill missing parts with zero)
	while (parts.size() < 3) {
		parts.push_back(0);
	}

	return parts;
}

// Function to compare two version numbers
bool KernelVersionParser::is_version_less(const std::string& v1, const std::string& v2) const {
	auto parts1 = parse_version(v1);
	auto parts2 = parse_version(v2);
	if (parts1.empty() || parts2.empty()) return false;

	// Compare major, minor, and patch versions
	for (int i = 0; i < 3; ++i) {
		if (parts1[i] < parts2[i]) return true;  // If version 1 is less than version 2, return true
		if (parts1[i] > parts2[i]) return false; // If version 1 is greater than version 2, return false
	}

	// If all parts are equal, return false (i.e., v1 is not less than v2)
	return false;  // If versions are equal, return false (strictly less)
}

// 纯版本串比较（与成员版 is_version_less 同语义；给自检/测试路径用，不需要 file_buf）
bool KernelVersionParser::version_less(const std::string& v1, const std::string& v2) {
	auto parse = [](const std::string& version) {
		std::vector<int> parts;
		std::string cur;
		for (char ch : version) {
			if (ch == '.' || ch == '-' || ch == ' ') { if (!cur.empty()) { parts.push_back(std::atoi(cur.c_str())); cur.clear(); } }
			else if (ch >= '0' && ch <= '9') cur.push_back(ch);
			else break;
		}
		if (!cur.empty()) parts.push_back(std::atoi(cur.c_str()));
		return parts;
	};
	auto a = parse(v1), b = parse(v2);
	size_t n = std::min(a.size(), b.size());
	for (size_t i = 0; i < n; ++i) {
		if (a[i] != b[i]) return a[i] < b[i];
	}
	return a.size() < b.size();
}
